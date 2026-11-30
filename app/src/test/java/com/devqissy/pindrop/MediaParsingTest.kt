package com.devqissy.pindrop

import com.devqissy.pindrop.engine.MediaResolver
import com.devqissy.pindrop.network.HtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaParsingTest {

    private val imagePin = """
        <html><head>
        <meta property="og:type" content="pinterestapp:pin"/>
        <meta property="og:image" content="https://i.pinimg.com/736x/aa/bb/cc/aabbccddeeff.jpg"/>
        <meta property="og:title" content="some pin"/>
        </head><body>
        <img src="https://i.pinimg.com/736x/11/22/33/related-pin-one.jpg"/>
        <img src="https://i.pinimg.com/736x/44/55/66/related-pin-two.jpg"/>
        </body></html>
    """.trimIndent()

    private val videoPin = """
        <html><head>
        <meta property="og:type" content="pinterestapp:pin"/>
        <meta property="og:image" content="https://i.pinimg.com/736x/aa/bb/cc/poster.jpg"/>
        </head><body>
        <script id="__PWS_DATA__" type="application/json">
        {"videos":{"videoUrls":[
          "https:\/\/v1.pinimg.com\/videos\/iht\/hevcMp4V2\/aa\/bb\/clip_t1.mp4",
          "https:\/\/v1.pinimg.com\/videos\/iht\/hls\/aa\/bb\/clip.m3u8",
          "https:\/\/v1.pinimg.com\/videos\/iht\/h265\/aa\/bb\/clip.m3u8",
          "https:\/\/v1.pinimg.com\/videos\/iht\/720p\/aa\/bb\/clip.mp4"
        ],"videoList":{"v720P":{"height":1024,"width":576,"url":"https:\/\/v1.pinimg.com\/videos\/iht\/720p\/aa\/bb\/clip.mp4"}}}}
        </script>
        </body></html>
    """.trimIndent()

    private val legacyOgVideoPin = """
        <html><head>
        <meta property="og:image" content="https://i.pinimg.com/736x/aa/bb/cc/poster.jpg"/>
        <meta property="og:video:url" content="https://v1.pinimg.com/videos/mc/720p/aa/bb/clip.mp4"/>
        </head></html>
    """.trimIndent()

    @Test
    fun `single image pin yields only its own image`() {
        val urls = HtmlParser.extractPinMedia(imagePin)
        assertEquals(listOf("https://i.pinimg.com/736x/aa/bb/cc/aabbccddeeff.jpg"), urls)
    }

    @Test
    fun `related pins are never part of the pin media`() {
        val urls = HtmlParser.extractPinMedia(imagePin)
        assertFalse(urls.any { it.contains("related-pin") })
    }

    @Test
    fun `video pin returns the h264 mp4 and never the poster`() {
        val urls = HtmlParser.extractPinMedia(videoPin)
        assertEquals(listOf("https://v1.pinimg.com/videos/iht/720p/aa/bb/clip.mp4"), urls)
        assertFalse(urls.any { it.contains("poster") })
        assertFalse(urls.any { it.contains("hevc") })
        assertFalse(urls.any { it.endsWith(".m3u8") })
    }

    @Test
    fun `legacy og video pin is still understood`() {
        val urls = HtmlParser.extractPinMedia(legacyOgVideoPin)
        assertEquals(listOf("https://v1.pinimg.com/videos/mc/720p/aa/bb/clip.mp4"), urls)
    }

    @Test
    fun `video pin with carousel poster does not leak images`() {
        val html = """
            <meta property="og:image" content="https://i.pinimg.com/736x/a/b/poster.jpg"/>
            <img src="https://i.pinimg.com/736x/a/b/related.jpg"/>
            <script>{"videos":{"videoUrls":["https://v1.pinimg.com/videos/iht/720p/a/b/v.mp4"]}}</script>
        """.trimIndent()
        assertEquals(listOf("https://v1.pinimg.com/videos/iht/720p/a/b/v.mp4"), HtmlParser.extractPinMedia(html))
    }

    @Test
    fun `escaped slashes and entities are normalised`() {
        val html = """<meta property="og:image" content="https://i.pinimg.com/736x/aa/bb/c.jpg?x=1&amp;y=2"/>"""
        val urls = HtmlParser.extractPinMedia(html)
        assertEquals(listOf("https://i.pinimg.com/736x/aa/bb/c.jpg?x=1&y=2"), urls)
    }

    @Test
    fun `direct media detection`() {
        assertTrue(MediaResolver.looksLikeDirectMedia("https://i.pinimg.com/736x/a/b/c.jpg"))
        assertTrue(MediaResolver.looksLikeDirectMedia("https://v1.pinimg.com/videos/mc/720p/x.mp4?tag=1"))
        assertFalse(MediaResolver.looksLikeDirectMedia("https://www.pinterest.com/pin/1234/"))
        assertFalse(MediaResolver.looksLikeDirectMedia("https://pin.it/abcd"))
    }

    @Test
    fun `video detection`() {
        assertTrue(MediaResolver.looksLikeVideo("https://v1.pinimg.com/videos/mc/720p/x.mp4"))
        assertFalse(MediaResolver.looksLikeVideo("https://i.pinimg.com/736x/a/b/c.jpg"))
    }

    @Test
    fun `pinterest page detection`() {
        assertTrue(MediaResolver.isPinterestPage("https://www.pinterest.com/pin/1234/"))
        assertTrue(MediaResolver.isPinterestPage("https://pin.it/abcd"))
        assertFalse(MediaResolver.isPinterestPage("https://example.com/image.jpg"))
    }
}
