// Tiny shared helpers for every page under web/ -- same no-build-step, plain fetch()+DOM
// pattern as admin.html, just factored out since index.html/playlists.html/fhz.html/admin.html
// all need them.

function $(id) { return document.getElementById(id); }

function escapeHtml(s) {
  return String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
}

async function fetchJson(url, options) {
  const r = await fetch(url, options);
  const text = await r.text();
  let json;
  try { json = text ? JSON.parse(text) : {}; } catch (e) { throw new Error("bad response from " + url); }
  if (!r.ok || json.error) throw new Error(json.error || ("HTTP " + r.status));
  return json;
}

function formatDuration(ms) {
  if (!ms) return "";
  const total = Math.round(ms / 1000);
  return Math.floor(total / 60) + ":" + String(total % 60).padStart(2, "0");
}

// Renders chord-annotated lyrics (e.g. "[G]Well it's a [D]long way") with each chord stacked
// above the lyric syllable it's played on, matching the native app's ChordLine composable
// (see MainActivity's parseChordLine/splitIntoWords).
function normalizeWhitespace(line) {
  return line.replace(/[ \t]+/g, " ");
}

// Splits on single spaces, keeping each word's trailing space attached so words read as
// continuous text once wrapped individually.
function splitIntoWords(text) {
  if (!text) return [];
  const parts = text.split(" ");
  const words = [];
  parts.forEach((part, i) => {
    const token = i === parts.length - 1 ? part : part + " ";
    if (token) words.push(token);
  });
  return words;
}

function parseChordLine(line) {
  const words = [];
  const firstBracket = line.indexOf("[");
  const leading = firstBracket > 0 ? line.slice(0, firstBracket) : "";
  splitIntoWords(leading).forEach((w) => words.push({ chord: "", text: w }));
  const re = /\[([^\]]+)]([^[]*)/g;
  let match;
  while ((match = re.exec(line))) {
    const chord = match[1];
    const tokens = splitIntoWords(match[2]);
    if (tokens.length === 0) {
      words.push({ chord, text: "" });
    } else {
      tokens.forEach((token, i) => words.push({ chord: i === 0 ? chord : "", text: token }));
    }
  }
  return words;
}

function renderChordLine(line) {
  const words = parseChordLine(normalizeWhitespace(line));
  return `<span class="chord-line">${words.map((w) => `
    <span class="chord-word">
      <span class="chord-name">${escapeHtml(w.chord || " ")}</span>
      <span class="chord-text">${escapeHtml(w.text || " ")}</span>
    </span>
  `).join("")}</span>`;
}

// ---- Word timings from align_lyrics.py (GET /api/songs/{id}/word-timings) ----
// Shared by karaoke.html and recording-studio.html; mirrors MainActivity.kt's contentLineSpans /
// karaokeTimedY.
const MIN_COVERAGE = 0.4; // below this share of words heard in the audio, timings are too guessy
const GLIDE_S = 0.5;      // how long the lyrics take to glide from one sung line to the next

// When each content line (index = line of song.content, one element per line in
// renderChordedLyrics) is sung: [{line, start, end}] in lyric order, or null if unusable.
function contentLineSpans(json) {
  if (!json || !Array.isArray(json.words) || !(json.coverage >= MIN_COVERAGE)) return null;
  const spans = [];
  let lastStart = 0;
  for (const w of json.words) {
    if (w.t == null || !(w.line >= 0)) continue;
    const te = Math.max(w.t, w.te ?? w.t);
    const span = spans.find((s) => s.line === w.line);
    if (span) { span.end = Math.max(span.end, te); continue; }
    // Line starts never go backwards, so gliding between lines always moves forward in time.
    const start = Math.max(w.t, lastStart);
    spans.push({ line: w.line, start, end: Math.max(te, start) });
    lastStart = start;
  }
  return spans.length ? spans : null;
}

// Where (y, from lineTop) the reading line should be at time, given [{line, start, end}] spans:
// on the line being sung, holding there while it's sung, then gliding to the next line over the
// last GLIDE_S before it starts. Before the first sung line it waits on that line; after the
// last, it stays put.
function timedY(spans, time, lineTop) {
  let i = -1;
  spans.forEach((s, k) => { if (s.start <= time) i = k; });
  if (i < 0) return lineTop(spans[0].line);
  const cur = spans[i], next = spans[i + 1];
  if (!next) return lineTop(cur.line);
  const glideStart = Math.max(next.start - GLIDE_S, cur.start);
  if (time <= glideStart || next.start <= glideStart) return lineTop(cur.line);
  const f = Math.min(1, Math.max(0, (time - glideStart) / (next.start - glideStart)));
  const eased = f * f * (3 - 2 * f);
  return lineTop(cur.line) + (lineTop(next.line) - lineTop(cur.line)) * eased;
}

function renderChordedLyrics(content) {
  return (content || "").split("\n").map((rawLine) => {
    if (/\[[^\]]+]/.test(rawLine)) return renderChordLine(rawLine);
    const line = normalizeWhitespace(rawLine).trim();
    return `<span class="lyric-line">${escapeHtml(line || " ")}</span>`;
  }).join("");
}

// Half-step chord transpose for the song views -- view-only, mirrors the native app's
// ChordTranspose.kt. Brackets also hold section labels ("[Chorus]", "[Riff 2 x2]"), so only
// text that parses as a whole chord is shifted; anything else is left as written.
const CHORD_SUFFIX = String.raw`(?:maj|min|mi|m|M|dim|aug|sus|[Aa]dd(?:[A-G][#b]?)?|no|[0-9]|\+|\(|\)|[#b](?=[0-9]))*`;
const CHORD_RE = new RegExp(String.raw`^[A-Ga-g][#b]?${CHORD_SUFFIX}(?:/[A-G][#b]?${CHORD_SUFFIX})?$`);
const SHARP_NAMES = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];
const FLAT_NAMES = ["C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"];
const NATURAL_PITCH = { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 };

// Spelled with flats when the original root was a flat, otherwise sharps; lowercase root stays lowercase.
function transposeChord(chord, semitones) {
  const trimmed = (chord || "").trim();
  if (semitones % 12 === 0 || !CHORD_RE.test(trimmed)) return chord;
  const names = trimmed[1] === "b" ? FLAT_NAMES : SHARP_NAMES;
  return trimmed.replace(/(^|\/|[Aa]dd)([A-Ga-g])([#b]?)/g, (_, prefix, letter, accidental) => {
    const pitch = NATURAL_PITCH[letter.toUpperCase()] + (accidental === "#" ? 1 : accidental === "b" ? -1 : 0) + semitones;
    const name = names[((pitch % 12) + 12) % 12];
    return prefix + (letter === letter.toLowerCase() ? name.toLowerCase() : name);
  });
}

function transposeContent(content, semitones) {
  if (semitones % 12 === 0) return content || "";
  return (content || "").replace(/\[([^\]]+)]/g, (_, chord) => "[" + transposeChord(chord, semitones) + "]");
}

// Song-view transpose buttons: drop transposeControlsHtml() into a page's song view, render the
// key with songKeyHtml(), then call wireTransposeControls(root, song) once the view is in the
// DOM. The shift lives in that closure, so re-rendering the view (e.g. moving to another song)
// starts back at 0. Pass onSave(semitones) to show a Save button that stores the shift.
function transposeControlsHtml() {
  return `<div class="transpose row">
    <span class="transpose-title">Transpose</span>
    <button class="secondary" data-shift="-1" title="Down a half step">− ½</button>
    <span class="transpose-amount">0</span>
    <button class="secondary" data-shift="1" title="Up a half step">+ ½</button>
    <button class="secondary transpose-reset" data-shift="0" style="display:none">Reset</button>
    <button class="transpose-save" style="display:none" title="Keep these chords and key as the song's own">💾 Save</button>
  </div>`;
}

function songKeyHtml(songKey) {
  return songKey ? `Key: <span class="song-key">${escapeHtml(songKey)}</span>` : "";
}

function wireTransposeControls(root, song, onSave) {
  let semitones = 0;
  const saveBtn = root.querySelector(".transpose-save");
  saveBtn.onclick = async () => {
    saveBtn.disabled = true;
    try { await onSave(semitones); } finally { saveBtn.disabled = false; }
  };
  root.querySelectorAll(".transpose button[data-shift]").forEach((btn) => {
    btn.onclick = () => {
      const shift = parseInt(btn.dataset.shift, 10);
      semitones = shift === 0 ? 0 : semitones + shift;
      root.querySelector(".lyrics").innerHTML = renderChordedLyrics(transposeContent(song.content, semitones));
      const keyEl = root.querySelector(".song-key");
      if (keyEl) keyEl.textContent = transposeChord(song.songKey, semitones);
      root.querySelector(".transpose-amount").textContent = semitones > 0 ? "+" + semitones : String(semitones);
      root.querySelector(".transpose-reset").style.display = semitones === 0 ? "none" : "";
      saveBtn.style.display = onSave && semitones % 12 !== 0 ? "" : "none";
    };
  });
}

// Song-view auto-scroll shared by shared.html and gig.html: touch the lyrics, wait 20s, then the
// window -- or the scrolling element passed to armAutoScroll(), as gig.html does -- scrolls
// ~12px/sec (same as the Android app's SongPerformanceView). Status text goes to the page's
// #scrollStatus pill; each page wires its own pointerdown -> armAutoScroll().
const AUTO_SCROLL_COUNTDOWN_SECONDS = 20;
const AUTO_SCROLL_PX_PER_SEC = 12;
const AUTO_SCROLL_TICK_MS = 50;
let scrollTimer = null;
let scrollRemainder = 0;

function setScrollStatus(text) {
  const el = $("scrollStatus");
  if (!el) return;
  el.textContent = text;
  el.style.display = text ? "block" : "none";
}

function stopAutoScroll() {
  clearInterval(scrollTimer);
  scrollTimer = null;
  setScrollStatus("");
}

function armAutoScroll(el) {
  clearInterval(scrollTimer);
  let secondsLeft = AUTO_SCROLL_COUNTDOWN_SECONDS;
  setScrollStatus(`Auto-scroll starting in ${secondsLeft}…`);
  scrollTimer = setInterval(() => {
    secondsLeft--;
    if (secondsLeft > 0) { setScrollStatus(`Auto-scroll starting in ${secondsLeft}…`); return; }
    clearInterval(scrollTimer);
    setScrollStatus("▶ Auto-scrolling");
    const pxPerTick = AUTO_SCROLL_PX_PER_SEC * (AUTO_SCROLL_TICK_MS / 1000);
    scrollRemainder = 0;
    scrollTimer = setInterval(() => {
      const maxY = el ? el.scrollHeight - el.clientHeight : document.documentElement.scrollHeight - window.innerHeight;
      if ((el ? el.scrollTop : window.scrollY) >= maxY - 1) { stopAutoScroll(); return; }
      // scrollBy drops fractional pixels on some browsers, so accumulate whole pixels.
      scrollRemainder += pxPerTick;
      const whole = Math.floor(scrollRemainder);
      if (whole >= 1) { (el || window).scrollBy(0, whole); scrollRemainder -= whole; }
    }, AUTO_SCROLL_TICK_MS);
  }, 1000);
}

// Tells the server where this page's audio is, so shared.html can follow along when the song
// playing is the shared one (the server ignores reports for any other song). getState() returns
// {songId, timed} while a song's audio is loaded (paused included), else null; timed is false for
// audio the word timings weren't made from (the guitar track). Reports twice a second, and right
// away on play / pause / seek.
function reportSharedPlayback(audio, getState) {
  const source = "web-" + Math.random().toString(36).slice(2);
  let reported = false;
  const send = () => {
    const state = audio.src ? getState() : null;
    if (!state && !reported) return;
    reported = !!state;
    const body = state
      ? { source, songId: state.songId, positionMs: Math.round(audio.currentTime * 1000), playing: !audio.paused,
          timed: state.timed !== false, durationMs: isFinite(audio.duration) ? Math.round(audio.duration * 1000) : 0 }
      : { source, songId: -1 };
    fetch("/api/shared-song/playback", {
      method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body), keepalive: true
    }).catch(() => {});
  };
  setInterval(send, 500);
  ["play", "pause", "seeked", "emptied"].forEach((ev) => audio.addEventListener(ev, send));
  window.addEventListener("pagehide", () => {
    if (reported) navigator.sendBeacon("/api/shared-song/playback",
      new Blob([JSON.stringify({ source, songId: -1 })], { type: "application/json" }));
  });
}

// Fills in the "Shared From <name>" nav label on every page (see shared.html) without having to
// hand-template the display name into every page's static nav block.
(async () => {
  const label = $("sharedNavLabel");
  if (!label) return;
  try {
    const settings = await fetchJson("/api/settings");
    label.textContent = settings.displayName ? "Shared From " + settings.displayName : "Shared";
  } catch (e) {
    label.textContent = "Shared";
  }
})();

// ---------------------------------------------------------------- button help
// Phones have no hover, so title="..." text never shows there. Two stand-ins, on every page:
//  - long-press any button that has a title to see it in a small popup;
//  - a "?" in the top corner (only on pages with icon-only buttons) lists those icons and what
//    each does, built from the same titles -- so give every icon-only button a title.
(function buttonHelp() {
  function isIconOnly(btn) {
    return btn.title && !/[A-Za-z]{3}/.test(btn.textContent || "");
  }

  let toastEl = null, toastTimer = null;
  function showHint(text, anchor) {
    if (!toastEl) {
      toastEl = document.createElement("div");
      toastEl.style.cssText = "position:fixed;z-index:10000;max-width:80vw;padding:8px 12px;border-radius:8px;" +
        "background:#222;color:#fff;font-size:15px;box-shadow:0 2px 10px rgba(0,0,0,.4);pointer-events:none";
      document.body.appendChild(toastEl);
    }
    toastEl.textContent = text;
    toastEl.style.display = "block";
    const r = anchor.getBoundingClientRect();
    const left = Math.max(8, Math.min(window.innerWidth - toastEl.offsetWidth - 8, r.left + r.width / 2 - toastEl.offsetWidth / 2));
    const top = r.top - toastEl.offsetHeight - 8;
    toastEl.style.left = left + "px";
    toastEl.style.top = (top < 8 ? r.bottom + 8 : top) + "px";
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { toastEl.style.display = "none"; }, 2500);
  }

  // Long-press: show the title instead of clicking.
  let pressTimer = null, pressed = null, suppressClick = false;
  document.addEventListener("touchstart", (e) => {
    const btn = e.target.closest && e.target.closest("button[title], a[title]");
    if (!btn) return;
    pressed = btn;
    pressTimer = setTimeout(() => { suppressClick = true; showHint(btn.title, btn); }, 500);
  }, { passive: true });
  const cancelPress = () => { clearTimeout(pressTimer); pressed = null; };
  document.addEventListener("touchend", cancelPress, { passive: true });
  document.addEventListener("touchmove", cancelPress, { passive: true });
  document.addEventListener("click", (e) => {
    if (suppressClick) { suppressClick = false; e.preventDefault(); e.stopPropagation(); }
  }, true);
  document.addEventListener("contextmenu", (e) => {
    if (e.target.closest && e.target.closest("button[title]")) e.preventDefault(); // no long-press menu
  });

  function openLegend() {
    const seen = new Set();
    const rows = [];
    document.querySelectorAll("button[title]").forEach((b) => {
      if (!isIconOnly(b) || !b.offsetParent || b.id === "buttonHelpBtn") return;
      const key = b.textContent.trim() + "|" + b.title;
      if (seen.has(key)) return;
      seen.add(key);
      rows.push(`<div style="display:flex;align-items:center;gap:12px;margin:6px 0">
        <span style="min-width:44px;text-align:center;padding:6px;border-radius:6px;background:rgba(127,127,127,.25)">${escapeHtml(b.textContent.trim())}</span>
        <span>${escapeHtml(b.title)}</span></div>`);
    });
    const overlay = document.createElement("div");
    overlay.style.cssText = "position:fixed;inset:0;z-index:10001;background:rgba(0,0,0,.55);display:flex;align-items:center;justify-content:center";
    overlay.innerHTML = `<div style="background:var(--panel,#fff);color:var(--text,#000);max-width:90vw;max-height:80vh;overflow:auto;padding:16px 20px;border-radius:12px">
      <h2 style="margin:0 0 8px;font-size:18px;text-transform:none;letter-spacing:0">What these buttons do</h2>
      ${rows.join("") || "<p>No icon buttons on this page.</p>"}
      <p class="sub" style="margin:10px 0 0;font-size:12px">Tip: long-press (or hover over) any button to see its name.</p>
      <div style="text-align:right;margin-top:10px"><button id="buttonHelpClose">Got it</button></div></div>`;
    overlay.onclick = (e) => { if (e.target === overlay || e.target.id === "buttonHelpClose") overlay.remove(); };
    document.body.appendChild(overlay);
  }

  function addHelpButton() {
    if (document.getElementById("buttonHelpBtn")) return;
    const hasIcons = [...document.querySelectorAll("button[title]")].some((b) => isIconOnly(b) && b.offsetParent);
    if (!hasIcons) return;
    const btn = document.createElement("button");
    btn.id = "buttonHelpBtn";
    btn.className = "secondary";
    btn.textContent = "?";
    btn.title = "What do these buttons do?";
    btn.style.cssText = "position:fixed;top:8px;right:8px;z-index:9999;width:34px;height:34px;padding:0;border-radius:50%;opacity:.85";
    btn.onclick = openLegend;
    document.body.appendChild(btn);
  }
  // Pages build their buttons after loading data, so look again whenever the page changes.
  const start = () => {
    addHelpButton();
    new MutationObserver(() => addHelpButton()).observe(document.body, { childList: true, subtree: true });
  };
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
  else start();
})();
