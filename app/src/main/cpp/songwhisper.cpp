// JNI side of com.songerizer.lyricsync.WhisperNative: loads a whisper.cpp model and transcribes a
// song's audio into words with times, for on-device lyric sync (LyricSyncJobs). Mirrors what
// align_lyrics.py asks of faster-whisper: English, beam search, no carrying context between
// windows (so one misheard line doesn't snowball), and word timing from cross-attention (DTW).

#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <string>
#include "whisper.h"

#define LOG_TAG "songwhisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static std::atomic<int> g_progress{0};
static std::atomic<bool> g_abort{false};

extern "C" JNIEXPORT jlong JNICALL
Java_com_songerizer_lyricsync_WhisperNative_initContext(JNIEnv *env, jobject, jstring model_path, jboolean dtw) {
    const char *path = env->GetStringUTFChars(model_path, nullptr);
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    // Word timing from the decoder's cross-attention (DTW), like faster-whisper's
    // word_timestamps -- plain token timestamps drift by a second or more on singing. DTW needs
    // flash attention off. The heads preset must match the model (WhisperModel.NAME: small.en).
    // It also nudges what whisper hears, which is why the gap pass loads a context without it.
    if (dtw) {
        cparams.flash_attn = false;
        cparams.dtw_token_timestamps = true;
        cparams.dtw_aheads_preset = WHISPER_AHEADS_SMALL_EN;
    }
    whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    LOGI("loaded model %s: %s", path, ctx ? "ok" : "FAILED");
    env->ReleaseStringUTFChars(model_path, path);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_songerizer_lyricsync_WhisperNative_freeContext(JNIEnv *, jobject, jlong context) {
    if (context != 0) whisper_free(reinterpret_cast<whisper_context *>(context));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_songerizer_lyricsync_WhisperNative_progress(JNIEnv *, jobject) {
    return g_progress.load();
}

extern "C" JNIEXPORT void JNICALL
Java_com_songerizer_lyricsync_WhisperNative_setAbort(JNIEnv *, jobject, jboolean abort) {
    g_abort.store(abort);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_songerizer_lyricsync_WhisperNative_transcribeWords(
        JNIEnv *env, jobject, jlong context, jfloatArray samples, jint threads, jint beam_size,
        jint offset_ms, jint duration_ms) {
    auto *ctx = reinterpret_cast<whisper_context *>(context);
    if (ctx == nullptr) return nullptr;

    // Greedy decoding hears only "[MUSIC]" on a lot of sung audio with this model -- keep beam
    // search (LyricSyncJobs passes 5, faster-whisper's default too).
    const bool beam = beam_size > 1;
    whisper_full_params params = whisper_full_default_params(
            beam ? WHISPER_SAMPLING_BEAM_SEARCH : WHISPER_SAMPLING_GREEDY);
    if (beam) params.beam_search.beam_size = beam_size;
    // When a window's first decode looks unreliable (a sung intro often does), whisper retries at
    // higher temperatures, sampling best_of candidates. The beam-search defaults leave best_of
    // at -1 -- one weak retry -- and Jolene's opening chorus came out as "[MUSIC]". whisper-cli
    // (and faster-whisper) keep 5.
    params.greedy.best_of = 5;
    params.n_threads = threads;
    // Part of the song only (0 = from the start / to the end). Pass the whole song and pick the
    // part here rather than cutting the audio: whisper scales its spectrogram to the loudest
    // moment of what it's given, and a cut-out intro alone gets heard as "[MUSIC]".
    params.offset_ms = offset_ms;
    params.duration_ms = duration_ms;
    params.language = "en";
    params.translate = false;
    // = faster-whisper's condition_on_previous_text=False: no_context only clears the prompt at
    // the start of whisper_full; within the song each 30 s window would still be prompted with the
    // previous one's text -- and an intro's "[MUSIC]" then snowballs through the whole track.
    params.no_context = true;
    params.n_max_text_ctx = 0;
    // Per-token times, as a fallback when DTW has none. No max_len/split_on_word: asking whisper
    // for one word per segment throws its decoding off (on a sung intro it loops, repeating a
    // line backwards) -- words are built from the tokens below instead, as faster-whisper does.
    params.token_timestamps = true;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.progress_callback = [](whisper_context *, whisper_state *, int progress, void *) {
        g_progress.store(progress);
    };
    params.abort_callback = [](void *) -> bool { return g_abort.load(); };

    g_progress.store(0);
    g_abort.store(false);
    const jsize n = env->GetArrayLength(samples);
    jfloat *pcm = env->GetFloatArrayElements(samples, nullptr);
    const int rc = whisper_full(ctx, params, pcm, n);
    env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
    if (rc != 0 || g_abort.load()) {
        LOGI("whisper_full returned %d (abort=%d)", rc, g_abort.load() ? 1 : 0);
        return nullptr;
    }

    // One line per word: t0, t1 (token timestamps), the DTW times of its first and last token
    // (-1 when there are none), then the text. All times in centiseconds. A word starts at each
    // token beginning with a space (whisper's BPE marks word starts that way); punctuation and
    // word pieces join the word before.
    std::string out;
    std::string word;
    int64_t w_t0 = 0, w_t1 = 0, first_dtw = -1, last_dtw = -1;
    auto flush = [&]() {
        if (!word.empty()) {
            // Tabs/newlines would break the line format; whisper words never need them.
            for (char &c : word) if (c == '\t' || c == '\n' || c == '\r') c = ' ';
            out += std::to_string(w_t0) + '\t' + std::to_string(w_t1) + '\t';
            out += std::to_string(first_dtw) + '\t' + std::to_string(last_dtw) + '\t';
            out += word;
            out += '\n';
        }
        word.clear();
        first_dtw = last_dtw = -1;
    };
    const whisper_token eot = whisper_token_eot(ctx);
    const int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; ++i) {
        const int n_tokens = whisper_full_n_tokens(ctx, i);
        for (int j = 0; j < n_tokens; ++j) {
            const whisper_token_data td = whisper_full_get_token_data(ctx, i, j);
            if (td.id >= eot) continue; // special tokens: [_BEG_], timestamps, end of text...
            const char *piece = whisper_full_get_token_text(ctx, i, j);
            if (piece == nullptr || *piece == '\0') continue;
            if (piece[0] == ' ' || word.empty()) {
                flush();
                w_t0 = td.t0;
            }
            word += piece;
            w_t1 = td.t1;
            if (td.t_dtw >= 0) {
                if (first_dtw < 0) first_dtw = td.t_dtw;
                last_dtw = td.t_dtw;
            }
        }
        flush(); // a word never runs across segments
    }
    g_progress.store(100);
    // NewStringUTF wants modified UTF-8; whisper emits standard UTF-8, which differs for
    // characters outside the BMP -- so build the jstring from bytes.
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(out.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte *>(out.data()));
    jclass string_class = env->FindClass("java/lang/String");
    jmethodID ctor = env->GetMethodID(string_class, "<init>", "([BLjava/lang/String;)V");
    jstring charset = env->NewStringUTF("UTF-8");
    return static_cast<jstring>(env->NewObject(string_class, ctor, bytes, charset));
}
