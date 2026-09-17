package com.songerizer.admin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class EnrichmentStatus(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val message: String? = null
)

/**
 * Runs the Admin screen's metadata-enrichment passes (technical/tempo/descriptive-tags/
 * word-density -- see MetadataEnrichment) as jobs owned by the process, not by whatever
 * triggered them: a pass started from the HTTP admin page keeps running -- and is visible and
 * cancellable -- from the native Admin screen too, and vice versa, and it survives the request
 * or the Composable that started it. That matters most for word-density, which can take many
 * minutes for a big library (several SpeechRecognizer round-trips per song) -- far too long to
 * hold open a single blocking HTTP request, and not something a Compose screen's own
 * rememberCoroutineScope should own either, since navigating away would cancel it.
 *
 * One job per [key] ("technical"/"tempo"/"descriptive-tags"/"word-density") at a time -- calling
 * [start] while that key is already running is a no-op. [statuses] is the single source of truth
 * both the HTML admin page (polled) and the native AdminScreen (collected as Compose state) read.
 *
 * [cancel] doesn't hard-cancel the coroutine (that would abort mid-song, or even mid-chunk for
 * word-density, discarding work that was already done and never written to the DB -- the next
 * run would then redo that same song from scratch). Instead it sets a flag [run] is expected to
 * poll cooperatively between songs, so whatever's currently in flight finishes and gets saved
 * before the pass actually stops.
 */
object EnrichmentJobs {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<String, Job>()
    private val cancelFlags = mutableMapOf<String, Boolean>()

    private val _statuses = MutableStateFlow<Map<String, EnrichmentStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, EnrichmentStatus>> = _statuses

    fun status(key: String): EnrichmentStatus = _statuses.value[key] ?: EnrichmentStatus()

    /** No-op if [key] is already running. [run] is one of MetadataEnrichment's suspend passes. */
    fun start(key: String, run: suspend ((done: Int, total: Int) -> Unit, shouldStop: () -> Boolean) -> String) {
        if (jobs[key]?.isActive == true) return
        synchronized(cancelFlags) { cancelFlags[key] = false }
        _statuses.update { it + (key to EnrichmentStatus(running = true)) }
        jobs[key] = scope.launch {
            val message = try {
                run(
                    { done, total ->
                        _statuses.update { it + (key to EnrichmentStatus(running = true, done = done, total = total)) }
                    },
                    { synchronized(cancelFlags) { cancelFlags[key] == true } }
                )
            } catch (e: Exception) {
                "Failed: ${e.message}"
            }
            _statuses.update { it + (key to EnrichmentStatus(running = false, message = message)) }
        }
    }

    /** No-op if [key] isn't running. See the class doc for why this doesn't cancel immediately. */
    fun cancel(key: String) {
        synchronized(cancelFlags) { cancelFlags[key] = true }
    }
}
