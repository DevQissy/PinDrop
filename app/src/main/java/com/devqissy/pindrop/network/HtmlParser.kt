package com.devqissy.pindrop.network

object HtmlParser {

    /**
     * Only the media that belongs to the pin itself.
     *
     * Video pins are the tricky part: Pinterest no longer emits `og:video` on
     * them, the mp4 lives in the page JSON (`"videos":{"videoUrls":[...],
     * "videoList":{"v720P":{"url":"...mp4"}}}`) while `og:image` is only the
     * poster/thumbnail. Returning the og:image for those pages is exactly why
     * the app used to save a thumbnail instead of the video, so as soon as a
     * playable video is found only that video is returned.
     */
    fun extractPinMedia(html: String): List<String> {
        val normalized = html.replace("\\/", "/")

        val videos = pinVideoUrls(normalized)
        if (videos.isNotEmpty()) return videos.take(1)

        return pinImageUrls(normalized)
    }

    fun extractMediaUrls(html: String): List<String> {
        val extractedUrls = mutableListOf<String>()

        extractedUrls.addAll(extractFromOpenGraph(html))
        extractedUrls.addAll(extractFromPinterestData(html))
        extractedUrls.addAll(extractFromCarousel(html))
        extractedUrls.addAll(extractFromPwsProps(html))
        extractedUrls.addAll(extractFromDirectUrls(html))

        return extractedUrls
            .map { normalize(it) }
            .filter { it.startsWith("http") }
            .distinct()
    }

    private fun pinImageUrls(html: String): List<String> {
        val urls = mutableListOf<String>()
        urls.addAll(ogImageUrls(html))
        urls.addAll(extractFromCarousel(html).filterNot { isMp4(it) })
        return urls
            .map { normalize(it) }
            .filter { it.startsWith("http") }
            .distinct()
    }

    /**
     * Every playable (mp4) video of the pin, best quality first.
     *
     * HLS/MPD manifests are intentionally ignored: the engine stores a single
     * file in the gallery and cannot remux a segmented stream.
     */
    private fun pinVideoUrls(html: String): List<String> {
        // Cheap gate: image pins carry no video keys at all. Without it a
        // promoted/ad pin could drag an unrelated mp4 into the gallery.
        val looksLikeVideoPin = html.contains("\"videoUrls\"") ||
                html.contains("\"videoList\"") ||
                html.contains("\"videos\"") ||
                html.contains("\"video_url\"") ||
                html.contains("og:video")
        if (!looksLikeVideoPin) return emptyList()

        val found = LinkedHashSet<String>()

        ogVideoUrls(html).forEach { url ->
            val clean = normalize(url)
            if (isMp4(clean)) found.add(clean)
        }

        // "videoList":{"v720P":{"height":1024,...,"url":"https://...mp4"}}
        val listEntry = Regex(
            """"[A-Za-z0-9_]{2,12}"\s*:\s*\{[^{}]*?"url"\s*:\s*"(https?://[^"]+?\.mp4[^"]*)"""",
            RegexOption.IGNORE_CASE
        )
        listEntry.findAll(html).forEach { found.add(normalize(it.groupValues[1])) }

        // "videoUrls":["https://...mp4","https://....m3u8", ...]
        val videoArray = Regex(""""videoUrls"\s*:\s*\[([^\]]*)\]""", RegexOption.IGNORE_CASE)
        videoArray.findAll(html).forEach { block ->
            mp4Regex.findAll(block.groupValues[1]).forEach { found.add(normalize(it.value)) }
        }

        // Other shapes: "video_url", "contentUrl", "src" ...
        directMp4KeyRegex.findAll(html).forEach { found.add(normalize(it.groupValues[1])) }

        // Older pages and story pins hide the file deeper in the JSON.
        if (found.isEmpty()) {
            mp4Regex.findAll(html).forEach { found.add(normalize(it.value)) }
        }

        return found
            .filter { it.startsWith("http") && isMp4(it) }
            .distinct()
            .sortedByDescending { videoRank(it) }
    }

    private val mp4Regex = Regex(
        """https?://[^"'\s\\<>]+?\.mp4(?:\?[^"'\s\\<>]*)?""",
        RegexOption.IGNORE_CASE
    )

    private val directMp4KeyRegex = Regex(
        """"(?:video_url|videoUrl|contentUrl|src)"\s*:\s*"(https?://[^"]+?\.mp4[^"]*)"""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Higher is better. Plain h264 (`/720p/`, `/1080p/`) beats HEVC/H265 here
     * because it plays everywhere — older devices, every gallery/video app.
     */
    fun videoRank(url: String): Int {
        val lower = url.lowercase()
        var score = 0
        Regex("""/(\d{3,4})p/""").find(lower)?.let {
            score += it.groupValues[1].toIntOrNull() ?: 0
        }
        if (lower.contains("hevc") || lower.contains("h265")) score -= 500
        if (lower.contains("h264") || lower.contains("avc")) score += 25
        return score
    }

    fun isMp4(url: String): Boolean =
        url.substringBefore('?').endsWith(".mp4", ignoreCase = true)

    private fun normalize(url: String): String =
        url.replace("&amp;", "&").replace("\\/", "/").trim()

    private fun ogVideoUrls(html: String): List<String> {
        val urls = mutableListOf<String>()
        val regex = Regex(
            """<meta[^>]*(?:property|name)=["']og:video(?::secure_url|:url)?["'][^>]*content=["']([^"']+)["']|<meta[^>]*content=["']([^"']+)["'][^>]*(?:property|name)=["']og:video(?::secure_url|:url)?["']""",
            RegexOption.IGNORE_CASE
        )
        regex.findAll(html).forEach { match ->
            val url = if (match.groupValues[1].isNotBlank()) match.groupValues[1] else match.groupValues[2]
            if (url.isNotBlank()) urls.add(url)
        }
        return urls
    }

    private fun ogImageUrls(html: String): List<String> {
        val urls = mutableListOf<String>()
        val regex = Regex(
            """<meta[^>]*(?:property|name)=["']og:image(?::secure_url)?["'][^>]*content=["']([^"']+)["']|<meta[^>]*content=["']([^"']+)["'][^>]*(?:property|name)=["']og:image(?::secure_url)?["']""",
            RegexOption.IGNORE_CASE
        )
        regex.findAll(html).forEach { match ->
            val url = if (match.groupValues[1].isNotBlank()) match.groupValues[1] else match.groupValues[2]
            if (url.isNotBlank()) urls.add(url)
        }
        return urls
    }

    private fun extractFromOpenGraph(html: String): List<String> =
        ogVideoUrls(html) + ogImageUrls(html)

    private fun extractFromPinterestData(html: String): List<String> {
        val urls = mutableListOf<String>()

        val dataSrcRegex = Regex("""data-src=["']([^"']+\.(?:mp4|mov|jpg|jpeg|png|webp|gif)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
        dataSrcRegex.findAll(html).forEach { urls.add(it.groupValues[1]) }

        val dataVideoRegex = Regex("""data-video-url=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        dataVideoRegex.findAll(html).forEach { urls.add(it.groupValues[1]) }

        val srcRegex = Regex("""src=["']([^"']+\.(?:mp4|mov|jpg|jpeg|png|webp|gif)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE)
        srcRegex.findAll(html).forEach { urls.add(it.groupValues[1]) }

        return urls
    }

    private fun extractFromCarousel(html: String): List<String> {
        val urls = mutableListOf<String>()

        // Pinterest's embedded JSON can't be parsed reliably, so pull URLs out
        // of the carousel_data block with a regex.
        val carouselDataRegex = Regex("""["']carousel_data["']\s*:\s*(\{.*?\})""", RegexOption.DOT_MATCHES_ALL)
        carouselDataRegex.findAll(html).forEach { match ->
            val jsonStr = match.groupValues[1]
            val urlRegex = Regex("""["']url["']\s*:\s*["']([^"']+)["']""")
            urlRegex.findAll(jsonStr).forEach { urls.add(it.groupValues[1]) }
            val originalRegex = Regex("""["']original["']\s*:\s*["']([^"']+)["']""")
            originalRegex.findAll(jsonStr).forEach { urls.add(it.groupValues[1]) }
            val largeRegex = Regex("""["']large["']\s*:\s*["']([^"']+)["']""")
            largeRegex.findAll(jsonStr).forEach { urls.add(it.groupValues[1]) }
        }

        // carousel_videos
        val carouselVideoRegex = Regex("""["']carousel_videos["']\s*:\s*(\[.*?\])""", RegexOption.DOT_MATCHES_ALL)
        carouselVideoRegex.findAll(html).forEach { match ->
            val jsonStr = match.groupValues[1]
            val urlRegex = Regex("""["']url["']\s*:\s*["']([^"']+)["']""")
            urlRegex.findAll(jsonStr).forEach {
                val url = it.groupValues[1]
                if (url.contains(".mp4")) urls.add(url)
            }
            val srcRegex = Regex("""["']src["']\s*:\s*["']([^"']+)["']""")
            srcRegex.findAll(jsonStr).forEach {
                val url = it.groupValues[1]
                if (url.contains(".mp4")) urls.add(url)
            }
        }

        return urls
    }

    private fun extractFromPwsProps(html: String): List<String> {
        val urls = mutableListOf<String>()

        val pwsRegex = Regex("""__PWS_INITIAL_PROPS__\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
        pwsRegex.findAll(html).forEach { match ->
            val jsonStr = match.groupValues[1]
            extractUrlsFromJsonString(jsonStr, urls)
        }

        val initialStateRegex = Regex("""__INITIAL_STATE__\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
        initialStateRegex.findAll(html).forEach { match ->
            val jsonStr = match.groupValues[1]
            extractUrlsFromJsonString(jsonStr, urls)
        }

        return urls
    }

    private fun extractUrlsFromJsonString(jsonStr: String, urls: MutableList<String>) {
        val mediaKeys = listOf("contentUrl", "url", "video", "image", "thumbnailUrl", "embedUrl", "original", "large", "src")
        mediaKeys.forEach { key ->
            val regex = Regex("""["']$key["']\s*:\s*["']([^"']+)["']""")
            regex.findAll(jsonStr).forEach {
                val url = it.groupValues[1]
                if (isMediaUrl(url)) urls.add(url)
            }
        }
    }

    private fun isMediaUrl(str: String): Boolean {
        return str.startsWith("http") && (str.contains(".mp4") || str.contains(".mov") ||
                str.contains(".jpg") || str.contains(".jpeg") || str.contains(".png") ||
                str.contains(".webp") || str.contains(".gif"))
    }

    private fun extractFromDirectUrls(html: String): List<String> {
        val urls = mutableListOf<String>()

        val pinimgVideoRegex = Regex("""https://v1\.pinimg\.com/[^"'\s>]+\.mp4""")
        pinimgVideoRegex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/")) }

        val pinimgOriginalRegex = Regex("""https://i\.pinimg\.com/originals/[^"'\s>]+""")
        pinimgOriginalRegex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/").trim('\\', '"', '\'')) }

        val pinimg736Regex = Regex("""https://i\.pinimg\.com/736x/[^"'\s>]+""")
        pinimg736Regex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/").trim('\\', '"', '\'')) }

        val pinimg1200Regex = Regex("""https://i\.pinimg\.com/1200x/[^"'\s>]+""")
        pinimg1200Regex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/").trim('\\', '"', '\'')) }

        // Local shadow of the class-level mp4Regex; this one permits backslashes.
        val mp4Regex = Regex("""https?://[^"'\s>]+\.mp4(?:\?[^"'\s>]*)?""")
        mp4Regex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/")) }

        val movRegex = Regex("""https?://[^"'\s>]+\.mov(?:\?[^"'\s>]*)?""")
        movRegex.findAll(html).forEach { urls.add(it.value.replace("\\/", "/")) }

        return urls
    }
}