package com.songerizer.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.songerizer.data.model.CHORD_SITES
import com.songerizer.data.model.ChordSiteHit
import com.songerizer.data.model.chordSiteHits
import com.songerizer.data.model.chordsOverLyricsToInline
import com.songerizer.data.remote.ClaudeClient
import org.json.JSONArray

/**
 * The page text "Use these chords" takes: what the user has selected, if anything; otherwise the
 * biggest <pre> on the page, which is where chord sites keep the sheet (its spacing is what lines
 * the chords up over the words).
 */
private const val SHEET_JS = """
(function() {
  var sel = window.getSelection ? String(window.getSelection()) : '';
  if (sel.trim().length > 20) return sel;
  var best = '';
  document.querySelectorAll('pre').forEach(function(p) {
    var t = p.innerText || '';
    if (t.length > best.length) best = t;
  });
  return best;
})()
"""

/**
 * Find chords: one web search for the song across [CHORD_SITES], then a tab for each site that
 * has it, showing that page. "Use these chords" converts the page's chord sheet (chords above the
 * words) to the app's inline [G] format and hands it to [onImport] with the site's name.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChordFinderDialog(
    title: String,
    artist: String,
    onDismiss: () -> Unit,
    onImport: (content: String, siteName: String) -> Unit
) {
    var searching by remember { mutableStateOf(true) }
    var hits by remember { mutableStateOf<List<ChordSiteHit>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableIntStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(title, artist) {
        val query = "\"$title\" ${artist.trim()} chords".trim()
        ClaudeClient.searchWeb(query, CHORD_SITES.flatMap { it.domains }, maxSearches = 3)
            .onSuccess { results ->
                hits = chordSiteHits(results.map { it.url to it.title }, title)
                if (hits.isEmpty()) message = "None of the chord sites came up for this song. Check the title and artist."
            }
            .onFailure { message = "Search failed: ${it.message}" }
        searching = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Chords for \"$title\"", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }

                when {
                    searching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Text("Searching chord sites…", modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                    hits.isEmpty() -> Text(message ?: "", modifier = Modifier.padding(16.dp))
                    else -> {
                        ScrollableTabRow(selectedTabIndex = selected, edgePadding = 8.dp) {
                            hits.forEachIndexed { i, hit ->
                                Tab(selected = i == selected, onClick = {
                                    selected = i
                                    message = null
                                    webView?.loadUrl(hit.url)
                                }, text = { Text("✓ ${hit.site.name}") })
                            }
                        }
                        message?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                        AndroidView(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    webViewClient = WebViewClient()
                                    loadUrl(hits[selected].url)
                                    webView = this
                                }
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.End
                        ) {
                            Button(onClick = {
                                val site = hits[selected].site.name
                                webView?.evaluateJavascript(SHEET_JS) { raw ->
                                    // evaluateJavascript hands back a JSON value: here a string.
                                    val text = runCatching { JSONArray("[$raw]").optString(0) }.getOrNull().orEmpty()
                                    val converted = chordsOverLyricsToInline(text)
                                    if (converted.isBlank() || !converted.contains("[")) {
                                        message = "Couldn't find the chord sheet on this page. Select it " +
                                            "(long-press, then drag), and tap Use these chords again."
                                    } else {
                                        onImport(converted, site)
                                    }
                                }
                            }) { Text("Use these chords") }
                        }
                    }
                }
            }
        }
    }
}
