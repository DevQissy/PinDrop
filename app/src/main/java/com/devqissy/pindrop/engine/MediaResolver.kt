package com.devqissy.pindrop.engine

import android.content.Context
import android.util.Log
import com.devqissy.pindrop.network.HtmlParser
import com.devqissy.pindrop.network.PinterestExtractor

/**
 * Turns whatever the user pasted into real, downloadable media URLs.
 *
 * Pinterest links point to an HTML page, not to a file. Downloading them with
 * a plain GET used to store an HTML document as ".jpg" — one of the reasons
 * the old engine produced broken files. Anything that isn't an obvious media
 * URL is resolved through [PinterestExtractor] first.
 */
object MediaResolver {

    private const val TAG = "MediaResolver"

    private val mediaExtension = Regex(
        """\.(jpe?g|png|webp|gif|bmp|heic|mp4|mov|m4v|webm)(?:$|\?)""",
        RegexOption.IGNORE_CASE
    )

    private const val MAX_FALLBACK_FILES = 12

    private val videoExtension = Regex("""\.(mp4|mov|m4v|webm)(?:$|\?)""", RegexOption.IGNORE_CASE)

    fun looksLikeDirectMedia(url: String): Boolean {
        val withoutQuery = url.substringBefore('?')
        return mediaExtension.containsMatchIn(withoutQuery)
    }

    fun isPinterestPage(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("pinterest.") || lower.contains("pin.it")
    }

    fun looksLikeVideo(url: String): Boolean {
        val withoutQuery = url.substringBefore('?')
        return videoExtension.containsMatchIn(withoutQuery)
    }

    suspend fun resolve(context: Context, url: String): List<String> {
        if (looksLikeDirectMedia(url)) return listOf(url)

        val primary = PinterestExtractor.extractPinMedia(context, url).getOrNull().orEmpty()
            .map { it.trim() }
            .filter { it.startsWith("http", ignoreCase = true) }
            .distinct()
        if (primary.isNotEmpty()) return preferVideo(primary).also {
            Log.d(TAG, "pin media for $url -> $it")
        }

        // Last resort: the page exposed no metadata, take what we can find but
        // keep the list short so we never flood the gallery.
        val fallback = PinterestExtractor.extractMediaUrls(context, url).getOrNull().orEmpty()
            .map { it.trim() }
            .filter { it.startsWith("http", ignoreCase = true) }
            .distinct()
        val result = if (fallback.any(::looksLikeVideo)) {
            preferVideo(fallback)
        } else {
            fallback.take(MAX_FALLBACK_FILES)
        }
        Log.d(TAG, "fallback media for $url -> $result")
        return result
    }

    // A video pin also exposes a poster image. Saving both left the user with
    // "just a thumbnail", so when the pin has a video only the best playable
    // rendition is returned.
    private fun preferVideo(urls: List<String>): List<String> {
        val videos = urls.filter(::looksLikeVideo)
        if (videos.isEmpty()) return urls
        return listOf(videos.maxByOrNull { HtmlParser.videoRank(it) } ?: videos.first())
    }
}