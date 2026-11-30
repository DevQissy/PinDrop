package com.devqissy.pindrop.ui.components

import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.devqissy.pindrop.R
import com.devqissy.pindrop.data.remote.RemoteDialog
import com.devqissy.pindrop.ui.theme.DarkTextPrimary
import com.devqissy.pindrop.ui.theme.DarkTextSecondary
import com.devqissy.pindrop.ui.theme.LightTextPrimary
import com.devqissy.pindrop.ui.theme.LightTextSecondary
import com.devqissy.pindrop.ui.theme.PinterestRed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

/**
 * دیالوگ پیغامِ سرور (بخش «banner» فایل JSON گیت‌هاب).
 *
 * • عنوان / کپشن / تصویر هر کدام اگر خالی باشند، نمایش داده نمی‌شوند.
 * • دو دکمهٔ پیش‌فرض: «لغو» و «تایید».
 * • اگر لینک سوییچ پر باشد، دکمهٔ تایید به «ادامه» تبدیل می‌شود و همان لینک
 *   را باز می‌کند.
 * • تصویر چسبیده به لبهٔ بالای دیالوگ است؛ GIF هم به‌صورت متحرک پخش می‌شود.
 */
@Composable
fun RemoteMessageDialog(
    config: RemoteDialog,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDarkTheme = isSystemInDarkTheme()
    val hasSwitch = config.switchUrl.isNotBlank()

    val containerColor = if (isDarkTheme) Color(0xFF1E1E1E) else Color(0xFFFFFFFF)
    val titleColor = if (isDarkTheme) DarkTextPrimary else LightTextPrimary
    val textColor = if (isDarkTheme) DarkTextSecondary else LightTextSecondary

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(containerColor)
            ) {
                if (config.imageUrl.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 12.dp)
                            .clip(RoundedCornerShape(16.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        RemoteImage(url = config.imageUrl, modifier = Modifier.fillMaxWidth())
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(top = 16.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (config.title.isNotBlank()) {
                        Text(
                            text = config.title,
                            color = titleColor,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (config.caption.isNotBlank()) {
                        if (config.title.isNotBlank()) Spacer(Modifier.height(10.dp))
                        Text(
                            text = config.caption,
                            color = textColor,
                            fontSize = 13.sp,
                            lineHeight = 21.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp)
                                .verticalScroll(rememberScrollState())
                        )
                    }

                    Spacer(Modifier.height(18.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(R.string.dialog_remote_cancel),
                                color = textColor,
                                fontSize = 13.sp
                            )
                        }
                        Button(
                            onClick = onConfirm,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PinterestRed),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(
                                    if (hasSwitch) R.string.dialog_remote_continue
                                    else R.string.dialog_remote_confirm
                                ),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/*  تصویر شبکه‌ای با پشتیبانی از GIF (بدون کتابخانهٔ اضافه)             */
/* ------------------------------------------------------------------ */

private object RemoteImageCache {
    private val cache = object : LruCache<String, ByteArray>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }

    fun get(url: String): ByteArray? = cache.get(url)

    fun put(url: String, bytes: ByteArray) {
        cache.put(url, bytes)
    }
}

private suspend fun downloadImageBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
    RemoteImageCache.get(url)?.let { return@withContext it }
    runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("User-Agent", "PinDrop-Android")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) return@runCatching null
            connection.inputStream.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > 12 * 1024 * 1024) null else bytes
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()?.also {
        if (it.isNotEmpty()) RemoteImageCache.put(url, it)
    }
}

private fun isGif(bytes: ByteArray): Boolean =
    bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte()

@Composable
private fun RemoteImage(url: String, modifier: Modifier = Modifier) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var gif by remember(url) { mutableStateOf<GifImage?>(null) }
    var loading by remember(url) { mutableStateOf(true) }

    LaunchedEffect(url) {
        loading = true
        val bytes = downloadImageBytes(url)
        if (bytes != null) {
            if (isGif(bytes) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                gif = withContext(Dispatchers.Default) { decodeGif(bytes) }
            }
            if (gif == null) {
                bitmap = withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            }
        }
        loading = false
    }

    // کادر تصویر هم‌نسبت با خود عکس است؛ بنابراین نه بریده می‌شود و نه کشیده
    val frame = modifier.heightIn(max = 260.dp)

    when {
        gif != null -> AnimatedGif(gif!!, frame.aspectRatio(gif!!.ratio))

        bitmap != null -> {
            val bmp = bitmap!!
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = frame.aspectRatio(bmp.width.toFloat() / bmp.height.toFloat())
            )
        }

        // جای‌نگه‌دار تا چیدمان هنگام دانلود نلرزد؛ در خطا کاملاً حذف می‌شود
        loading -> Box(
            frame.aspectRatio(FALLBACK_RATIO)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
        )

        else -> Spacer(Modifier.height(0.dp))
    }
}

/** نسبت تصویر جایگزین تا پیش از دانلود */
private const val FALLBACK_RATIO = 2.5f

private class GifImage(val drawable: Drawable, val ratio: Float)

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeGif(bytes: ByteArray): GifImage? = runCatching {
    val direct = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes) }
    direct.rewind()
    val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(direct))
    val width = drawable.intrinsicWidth
    val height = drawable.intrinsicHeight
    if (width <= 0 || height <= 0) return@runCatching null
    GifImage(drawable, width.toFloat() / height.toFloat())
}.getOrNull()

@RequiresApi(Build.VERSION_CODES.P)
@Composable
private fun AnimatedGif(image: GifImage, modifier: Modifier = Modifier) {
    val drawable = image.drawable
    AndroidView(
        modifier = modifier,
        factory = { context ->
            ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_XY }
        },
        update = { view ->
            if (view.drawable !== drawable) view.setImageDrawable(drawable)
            if (drawable is AnimatedImageDrawable) {
                drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                if (!drawable.isRunning) drawable.start()
            }
        }
    )
}
