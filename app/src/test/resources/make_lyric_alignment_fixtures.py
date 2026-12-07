"""
Regenerates lyric_alignment_fixtures.txt, which LyricAlignmentTest uses to check that the app's
Kotlin port (lyricsync/LyricAlignment.kt) gives the same results as align_lyrics.py. Run from the
repo root after changing either:

    python app/src/test/resources/make_lyric_alignment_fixtures.py [--from-db songs.db]

The default cases are synthetic lyrics (chords, section labels, tabs, chord-only lines, repeat
marks...) with fake Whisper output -- dropped, misheard, extra and out-of-place words, glued
"gonna-be" words and long instrumental gaps. --from-db uses real songs instead, for a wider
one-off check (don't commit that output).
"""
import argparse
import base64
import random
import sqlite3
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[4]))
import align_lyrics as A  # noqa: E402

VOCAB = ("love you baby night road home river heart don't can't ’til rock-n-roll down town light "
         "fire rain sun moon gonna wanna be the a I and of my your we're never always").split()
CHORDS = ["[G]", "[Am7]", "[C]", "[D/F#]", "[Em]", "[Bb]", "[F#m]"]


def synthetic_song(rng: random.Random) -> str:
    lines = []
    for _ in range(rng.randint(6, 30)):
        kind = rng.random()
        if kind < 0.08:
            lines.append(rng.choice(["CHORUS:", "Verse 2", "[Chorus]", "(Bridge)", "Intro:", "Solo x2", "Pre-chorus"]))
        elif kind < 0.12:
            lines.append(rng.choice(["e|---3---2---|", "B|-----1-----|", "D7   Am7   G", "G  C  D", "--- riff ---"]))
        elif kind < 0.15:
            lines.append("")
        else:
            words = []
            for _ in range(rng.randint(2, 9)):
                w = rng.choice(VOCAB)
                if rng.random() < 0.25:
                    cut = rng.randint(0, len(w))
                    w = w[:cut] + rng.choice(CHORDS) + w[cut:]
                words.append(w)
            line = " ".join(words)
            if rng.random() < 0.1:
                line = "Chorus: " + line
            if rng.random() < 0.08:
                line += " x2"
            if rng.random() < 0.1:
                line += ","
            lines.append(line)
    return "\n".join(lines)


def fake_heard(rng: random.Random, lyrics: list[dict]) -> list[dict]:
    """Whisper-ish output for the lyrics, as the raw words transcribe_words would read before splitting."""
    heard, t = [], rng.uniform(0, 15)
    for w in lyrics:
        r = rng.random()
        if r < 0.04:
            t += rng.uniform(15, 40)  # instrumental break
        if r < 0.15:
            t += 0.4
            continue  # Whisper missed it
        word = w["w"]
        if rng.random() < 0.1 and len(word) > 2:
            i = rng.randrange(len(word))
            word = word[:i] + rng.choice("aeiouxyz") + word[i + 1:]
        if rng.random() < 0.03:
            word = word + "-" + rng.choice(VOCAB)
        dur = rng.uniform(0.15, 0.6)
        heard.append({"w": " " + word, "t": t, "te": t + dur})
        t += dur + rng.uniform(0.0, 0.3)
        if rng.random() < 0.05:
            heard.append({"w": " " + rng.choice(VOCAB), "t": t, "te": t + 0.3})
            t += 0.35
    for _ in range(rng.randint(0, 3)):  # stray common words far away
        pos = rng.uniform(0, t + 30)
        heard.append({"w": rng.choice(["I", "the", "love", "you"]), "t": pos, "te": pos + 0.2})
    heard.sort(key=lambda h: h["t"])
    return heard


def split_like_transcribe(raw: list[dict]) -> list[dict]:
    out = []
    for h in raw:
        for piece in A.re.split(r"[\s-]+", h["w"].strip()):
            if A.norm(piece):
                out.append({"w": piece, "t": round(h["t"], 2), "te": round(h["te"], 2)})
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--from-db", type=Path)
    ap.add_argument("--out", type=Path, default=Path(__file__).with_name("lyric_alignment_fixtures.txt"))
    args = ap.parse_args()
    rng = random.Random(1234)
    if args.from_db:
        con = sqlite3.connect(args.from_db)
        contents = [r[0] for r in con.execute("SELECT content FROM songs WHERE content IS NOT NULL ORDER BY id")]
    else:
        contents = [synthetic_song(rng) for _ in range(60)]

    out = []
    for content in contents:
        lyrics = A.tokenize_lyrics(content)
        raw = fake_heard(rng, lyrics) if lyrics else []
        heard = split_like_transcribe(raw)
        if lyrics:
            match = A.align([A.norm(w["w"]) for w in lyrics], [A.norm(h["w"]) for h in heard])
            A.drop_outliers(lyrics, match, heard)
            A.assign_times(lyrics, heard, match)
        out.append("#SONG " + base64.b64encode(content.encode("utf-8")).decode("ascii"))
        for h in raw:
            out.append("H\t" + base64.b64encode(h["w"].encode("utf-8")).decode("ascii") + f"\t{h['t']!r}\t{h['te']!r}")
        for w in lyrics:
            t = "" if w["t"] is None else repr(w["t"])
            te = "" if w["te"] is None else repr(w["te"])
            out.append(f"W\t{base64.b64encode(w['w'].encode('utf-8')).decode('ascii')}\t{w['s']}\t{w['e']}\t{w['line']}\t{t}\t{te}\t{w['m']}")
    # A few direct similarity checks, including ties that depend on find_longest_match's order.
    for a, b in [("love", "loves"), ("abcabc", "cbacba"), ("tonight", "tonite"), ("aaab", "abaa"), ("x", "y"),
                 ("rocknroll", "rockandroll"), ("gonna", "going")]:
        out.append(f"S\t{a}\t{b}\t{A.SequenceMatcher(None, a, b).ratio()!r}")
    args.out.write_text("\n".join(out) + "\n", encoding="utf-8")
    print(f"wrote {len(contents)} songs to {args.out}")


if __name__ == "__main__":
    main()
