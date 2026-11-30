package com.devqissy.pindrop

import com.devqissy.pindrop.data.remote.RemoteConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteConfigTest {

    private val json = """
        {
          "banner": {
            "show": true,
            "title": "یک جهش کامل!",
            "text": "خط اول\nخط دوم",
            "image": "https://example.com/a.png",
            "link": "https://myket.ir/app/com.devqissy.grabbo"
          }
        }
    """.trimIndent()

    @Test
    fun `parses the banner section`() {
        val d = RemoteConfig.parse(json)
        assertTrue(d.enabled)
        assertEquals("یک جهش کامل!", d.title)
        assertEquals("خط اول\nخط دوم", d.caption)
        assertEquals("https://example.com/a.png", d.imageUrl)
        assertEquals("https://myket.ir/app/com.devqissy.grabbo", d.switchUrl)
        assertTrue(d.hasContent)
    }

    @Test
    fun `disabled banner has no content`() {
        val d = RemoteConfig.parse("""{"banner":{"show":false}}""")
        assertFalse(d.enabled)
        assertFalse(d.hasContent)
    }

    @Test
    fun `persian keys are accepted`() {
        val d = RemoteConfig.parse("""{"banner":{"نمایش":"بله","عنوان":"تست","متن":"متن"}}""")
        assertTrue(d.enabled)
        assertEquals("تست", d.title)
        assertEquals("متن", d.caption)
    }

    /** همان محتوای فعلی مخزن app-configs/pindrop.json */
    private val liveConfig = """
        {
          "banner": {
            "show": false,
            "title": "یک جهش کامل!",
            "text": "از همراهی شما با Pin Drop سپاسگزاریم 💙\nاین اپلیکیشن از ۱۰ آذر ۱۴۰۵ به‌روزرسانی رسمی دریافت نخواهد کرد.",
            "image": "https://raw.githubusercontent.com/qissy-pc/app-configs/main/images/grabbo-in-pindrop.png",
            "link": ""
          }
        }
    """.trimIndent()

    @Test
    fun `live pindrop json is understood`() {
        val d = RemoteConfig.parse(liveConfig)
        assertFalse(d.enabled)
        assertEquals("یک جهش کامل!", d.title)
        assertTrue(d.caption.contains("Pin Drop"))
        assertTrue(d.imageUrl.endsWith("grabbo-in-pindrop.png"))
        assertEquals("", d.switchUrl)
        assertTrue(d.hasContent)
    }
}
