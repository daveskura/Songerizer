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

function renderChordedLyrics(content) {
  return (content || "").split("\n").map((rawLine) => {
    if (/\[[^\]]+]/.test(rawLine)) return renderChordLine(rawLine);
    const line = normalizeWhitespace(rawLine).trim();
    return `<span class="lyric-line">${escapeHtml(line || " ")}</span>`;
  }).join("");
}

// Song-view auto-scroll shared by shared.html and gig.html: touch the lyrics, wait 10s, then the
// window scrolls ~12px/sec (same as the Android app's SongPerformanceView). Status text goes to
// the page's #scrollStatus pill; each page wires its own pointerdown -> armAutoScroll().
const AUTO_SCROLL_COUNTDOWN_SECONDS = 10;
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

function armAutoScroll() {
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
      const maxY = document.documentElement.scrollHeight - window.innerHeight;
      if (window.scrollY >= maxY - 1) { stopAutoScroll(); return; }
      // scrollBy drops fractional pixels on some browsers, so accumulate whole pixels.
      scrollRemainder += pxPerTick;
      const whole = Math.floor(scrollRemainder);
      if (whole >= 1) { window.scrollBy(0, whole); scrollRemainder -= whole; }
    }, AUTO_SCROLL_TICK_MS);
  }, 1000);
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
