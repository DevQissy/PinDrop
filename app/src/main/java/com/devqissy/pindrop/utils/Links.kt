package com.devqissy.pindrop.utils

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * باز کردن لینک بیرونی با مدیریت «هیچ برنامه‌ای پیدا نشد».
 * لینک‌های `myket://details?id=...` در صورت نبود مایکت به نسخهٔ وب همان صفحه
 * هدایت می‌شوند تا کاربر دست‌خالی برنگردد.
 */
object Links {

    fun open(context: Context, url: String): Boolean {
        val target = url.trim()
        if (target.isEmpty()) return false

        if (launch(context, target)) return true

        val web = myketWebFallback(target) ?: return false
        return launch(context, web)
    }

    private fun launch(context: Context, url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /** `myket://details?id=PKG` یا `myket://app/PKG` → `https://myket.ir/app/PKG` */
    private fun myketWebFallback(url: String): String? {
        if (!url.startsWith("myket://")) return null
        val pkg = runCatching {
            Uri.parse(url).getQueryParameter("id")
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: url.substringAfterLast('/').takeIf { it.contains('.') }
            ?: return null
        return "https://myket.ir/app/$pkg"
    }
}
