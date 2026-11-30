package com.devqissy.pindrop.data.remote

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Banner dialog whose content is served from a GitHub JSON file.
 *
 * @param enabled value of `show` — when false the dialog never opens
 * @param title optional heading
 * @param caption optional body text
 * @param imageUrl optional image or GIF URL
 * @param switchUrl when set, the confirm button becomes "continue" and opens this link
 */
data class RemoteDialog(
    val enabled: Boolean = false,
    val title: String = "",
    val caption: String = "",
    val imageUrl: String = "",
    val switchUrl: String = ""
) {
    // An empty dialog (no text, image, or link) would render as a blank box.
    val hasContent: Boolean
        get() = title.isNotBlank() || caption.isNotBlank() ||
                imageUrl.isNotBlank() || switchUrl.isNotBlank()
}

/**
 * Reads the banner dialog from a JSON file on GitHub.
 *
 * Expected shape:
 * ```
 * {
 *   "banner": { "show": true, "title": "...", "text": "...", "image": "...", "link": "..." }
 * }
 * ```
 *
 * Cached in SharedPreferences so the last known good copy is available on the
 * next launch or while offline. The dialog is shown at most once per 24h.
 */
object RemoteConfig {

    private const val TAG = "RemoteConfig"

    // A normal github.com/.../blob/... URL is rewritten to its raw form on the fly.
    const val DEFAULT_URL =
        "https://github.com/qissy-pc/app-configs/blob/main/pindrop.json"

    private const val FILE = "pindrop.remote"
    private const val KEY_RAW = "raw_json"
    private const val KEY_SHOWN_AT = "dialog_shown_at"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    private const val DIALOG_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private val _dialog = MutableStateFlow(RemoteDialog())
    val dialog: StateFlow<RemoteDialog> = _dialog

    fun loadCache(context: Context) {
        val raw = prefs(context).getString(KEY_RAW, null) ?: return
        runCatching { parse(raw) }.getOrNull()?.let { _dialog.value = it }
    }

    // A failed fetch keeps the previous content untouched.
    suspend fun refresh(context: Context, url: String = DEFAULT_URL): Boolean =
        withContext(Dispatchers.IO) {
            if (url.isBlank()) return@withContext false
            try {
                val raw = download(url)
                val parsed = parse(raw)
                if (parsed != _dialog.value) _dialog.value = parsed
                prefs(context).edit().putString(KEY_RAW, raw).apply()
                Log.i(TAG, "config refreshed (show=${parsed.enabled})")
                true
            } catch (t: Throwable) {
                Log.w(TAG, "refresh failed: ${t.message}")
                false
            }
        }

    fun canShowDialog(context: Context): Boolean {
        val last = prefs(context).getLong(KEY_SHOWN_AT, 0L)
        return System.currentTimeMillis() - last >= DIALOG_INTERVAL_MS
    }

    fun markDialogShown(context: Context) {
        prefs(context).edit().putLong(KEY_SHOWN_AT, System.currentTimeMillis()).apply()
    }

    private fun download(url: String): String {
        val connection = (URL(normalize(url)).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PinDrop-Android")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) error("HTTP $code")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    // github.com/.../blob/... → raw.githubusercontent.com/...
    private fun normalize(url: String): String {
        var u = url.trim()
        if (u.startsWith("github.com/")) u = "https://$u"
        return u
            .replace("https://github.com/", "https://raw.githubusercontent.com/")
            .replace("http://github.com/", "https://raw.githubusercontent.com/")
            .replace("/blob/", "/")
    }

    // Persian keys are accepted on purpose so the JSON can be edited by hand.
    fun parse(raw: String): RemoteDialog {
        val root = JSONObject(raw.trim().removePrefix("\uFEFF"))
        val obj = root.optJSONObject("banner")
            ?: root.optJSONObject("dialog")
            ?: root.optJSONObject("message")
            ?: root.optJSONObject("پیغام")
            ?: JSONObject()

        return RemoteDialog(
            enabled = obj.boolValue("نمایش", "فعال", "enabled", "show", "active"),
            title = obj.textValue("عنوان", "تیتر", "title"),
            caption = obj.textValue("کپشن", "متن", "caption", "body", "text"),
            imageUrl = obj.textValue("تصویر", "عکس", "image", "imageUrl", "photo"),
            switchUrl = obj.textValue("سوییچ", "لینک سوییچ", "switch", "link", "url")
        )
    }

    private fun JSONObject.textValue(vararg keys: String): String {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            val value = optString(key).trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) return value
        }
        return ""
    }

    private fun JSONObject.boolValue(vararg keys: String): Boolean {
        for (key in keys) {
            if (!has(key) || isNull(key)) continue
            return when (val value = opt(key)) {
                is Boolean -> value
                is Number -> value.toInt() != 0
                is String -> value.trim().lowercase() in
                        setOf("true", "1", "yes", "on", "ترو", "فعال", "بله")
                else -> false
            }
        }
        return false
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}