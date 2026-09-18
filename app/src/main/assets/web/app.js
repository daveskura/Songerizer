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
