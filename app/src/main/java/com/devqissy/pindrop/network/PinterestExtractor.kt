package com.devqissy.pindrop.network

import android.content.Context
import com.devqissy.pindrop.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

object PinterestExtractor {

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .build()

    suspend fun extractMediaUrls(
        context: Context,
        pinUrl: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val finalUrl = resolveShortUrl(pinUrl)
            val html = fetchHtml(finalUrl)
            var urls = HtmlParser.extractMediaUrls(html)

            if (urls.isEmpty()) {
                val renderedHtml = WebViewHelper.getHtmlFromWebView(context, finalUrl)
                if (renderedHtml.isNotBlank()) {
                    urls = HtmlParser.extractMediaUrls(renderedHtml)
                }
            }

            if (urls.isEmpty()) {
                Result.failure(Exception(context.getString(R.string.download_no_media_found)))
            } else {
                Result.success(urls.distinct())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Pin-scoped extraction — og:video / og:image / carousel only. Falls back
     * to the WebView renderer when the plain HTML has no metadata.
     */
    suspend fun extractPinMedia(
        context: Context,
        pinUrl: String
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val finalUrl = resolveShortUrl(pinUrl)
            var urls = HtmlParser.extractPinMedia(fetchHtml(finalUrl))

            if (urls.isEmpty()) {
                val renderedHtml = WebViewHelper.getHtmlFromWebView(context, finalUrl)
                if (renderedHtml.isNotBlank()) {
                    urls = HtmlParser.extractPinMedia(renderedHtml)
                }
            }

            if (urls.isEmpty()) {
                Result.failure(Exception(context.getString(R.string.download_no_media_found)))
            } else {
                Result.success(urls.distinct())
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun resolveShortUrl(shortUrl: String): String {
        if (!shortUrl.contains("pin.it")) return shortUrl

        return try {
            val request = Request.Builder()
                .url(shortUrl)
                .method("HEAD", null)
                .build()
            val response = okHttpClient.newCall(request).execute()
            val location = response.header("Location")
            response.close()
            location ?: shortUrl
        } catch (e: Exception) {
            shortUrl
        }
    }

    private suspend fun fetchHtml(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        val response = okHttpClient.newCall(request).execute()
        val body = response.body?.string() ?: ""
        response.close()
        return body
    }
}