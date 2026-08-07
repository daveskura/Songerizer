package com.songerizer.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private const val TAG = "YouTubeSearch"

data class YouTubeSearchResult(
    val title: String,
    val uploaderName: String,
    val url: String,
    val durationSeconds: Long,
    val viewCount: Long
)

private var initialized = false

internal fun ensureInitialized() {
    if (!initialized) {
        NewPipe.init(NewPipeDownloader)
        initialized = true
    }
}

suspend fun searchYouTube(query: String): Result<List<YouTubeSearchResult>> = withContext(Dispatchers.IO) {
    try {
        ensureInitialized()
        val extractor = ServiceList.YouTube.getSearchExtractor(query)
        extractor.fetchPage()
        val results = extractor.initialPage.items
            .filterIsInstance<StreamInfoItem>()
            .map { item ->
                YouTubeSearchResult(
                    title = item.name,
                    uploaderName = item.uploaderName ?: "",
                    url = item.url,
                    durationSeconds = item.duration,
                    viewCount = item.viewCount
                )
            }
        Result.success(results)
    } catch (e: LinkageError) {
        Log.e(TAG, "LinkageError during search", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    } catch (e: Exception) {
        Log.e(TAG, "Exception during search", e)
        Result.failure(Exception("${e.javaClass.simpleName}: ${e.message}", e))
    }
}
