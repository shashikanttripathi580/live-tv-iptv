package com.iptv.player.data

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

object M3uParser {

    private val attrRegex = Regex("""([a-zA-Z0-9-]+)="([^"]*)"""")

    fun parse(inputStream: InputStream): List<Channel> {
        val channels = ArrayList<Channel>(4096)
        val seenUrls = HashSet<String>(4096)

        parseEntries(inputStream) { id, name, logo, group, url, referrer, userAgent ->
            if (seenUrls.add(url)) {
                channels.add(
                    Channel(
                        id = id ?: url.hashCode().toString(),
                        name = name,
                        logoUrl = logo,
                        group = normalizeCategory(group),
                        streamUrl = url,
                        httpReferrer = referrer,
                        httpUserAgent = userAgent
                    )
                )
            }
        }

        return channels
    }

    /**
     * Parses index.language.m3u where group-title represents the stream language.
     * Returns a map of streamUrl -> set of languages, plus fallback Channel objects.
     */
    fun parseLanguageIndex(inputStream: InputStream): Pair<Map<String, Set<String>>, List<Channel>> {
        val urlLanguages = HashMap<String, MutableSet<String>>(4096)
        val channelsByUrl = LinkedHashMap<String, Channel>(4096)

        parseEntries(inputStream) { id, name, logo, group, url, referrer, userAgent ->
            val langs = urlLanguages.getOrPut(url) { LinkedHashSet() }
            if (group.isNotBlank() && group != "General" && group != "Undefined") {
                langs.add(group)
            }
            if (!channelsByUrl.containsKey(url)) {
                channelsByUrl[url] = Channel(
                    id = id ?: url.hashCode().toString(),
                    name = name,
                    logoUrl = logo,
                    group = "General",
                    streamUrl = url,
                    httpReferrer = referrer,
                    httpUserAgent = userAgent
                )
            }
        }

        return urlLanguages to channelsByUrl.values.toList()
    }

    private inline fun parseEntries(
        inputStream: InputStream,
        onEntry: (
            id: String?,
            name: String,
            logo: String?,
            group: String,
            url: String,
            referrer: String?,
            userAgent: String?
        ) -> Unit
    ) {
        BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8), 32 * 1024).use { reader ->
            var pendingName: String? = null
            var pendingLogo: String? = null
            var pendingGroup = "General"
            var pendingId: String? = null
            var pendingReferrer: String? = null
            var pendingUserAgent: String? = null

            var line: String? = reader.readLine()
            while (line != null) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) {
                    line = reader.readLine()
                    continue
                }

                when {
                    trimmed.startsWith("#EXTINF:", ignoreCase = true) -> {
                        val commaIndex = findMetadataSplitIndex(trimmed)
                        val metaPart = if (commaIndex != -1) trimmed.substring(0, commaIndex) else trimmed
                        val titlePart = if (commaIndex != -1 && commaIndex + 1 < trimmed.length) {
                            trimmed.substring(commaIndex + 1).trim()
                        } else {
                            ""
                        }

                        var logo: String? = null
                        var group = "General"
                        var id: String? = null
                        var tvgName: String? = null
                        var referrer: String? = null
                        var userAgent: String? = null

                        for (match in attrRegex.findAll(metaPart)) {
                            val key = match.groupValues[1].lowercase()
                            val value = match.groupValues[2].trim()
                            if (value.isEmpty()) continue
                            when (key) {
                                "tvg-logo" -> logo = value
                                "group-title" -> group = value.split(';').firstOrNull()?.trim().orEmpty().ifEmpty { "General" }
                                "tvg-id" -> id = value
                                "tvg-name" -> tvgName = value
                                "http-referrer" -> referrer = value
                                "http-user-agent" -> userAgent = value
                            }
                        }

                        pendingName = titlePart.ifEmpty { tvgName ?: "Unknown Channel" }
                        pendingLogo = logo
                        pendingGroup = group
                        pendingId = id
                        pendingReferrer = referrer
                        pendingUserAgent = userAgent
                    }

                    trimmed.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val opt = trimmed.substringAfter("#EXTVLCOPT:", "").trim()
                        when {
                            opt.startsWith("http-referrer=", ignoreCase = true) -> {
                                val v = opt.substringAfter("=").trim()
                                if (v.isNotEmpty()) pendingReferrer = v
                            }
                            opt.startsWith("http-user-agent=", ignoreCase = true) -> {
                                val v = opt.substringAfter("=").trim()
                                if (v.isNotEmpty()) pendingUserAgent = v
                            }
                        }
                    }

                    trimmed.startsWith("#") -> {
                        // Skip other extended directives
                    }

                    else -> {
                        if (pendingName != null && (trimmed.startsWith("http://") || trimmed.startsWith("https://"))) {
                            onEntry(
                                pendingId,
                                pendingName,
                                pendingLogo,
                                pendingGroup,
                                trimmed,
                                pendingReferrer,
                                pendingUserAgent
                            )
                        }
                        pendingName = null
                        pendingLogo = null
                        pendingGroup = "General"
                        pendingId = null
                        pendingReferrer = null
                        pendingUserAgent = null
                    }
                }

                line = reader.readLine()
            }
        }
    }

    private fun findMetadataSplitIndex(extinfLine: String): Int {
        var inQuotes = false
        for (i in extinfLine.indices) {
            when (extinfLine[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) return i
            }
        }
        return -1
    }

    /**
     * Maps 30+ raw iptv-org group-title values into clean OTT categories.
     */
    fun normalizeCategory(raw: String): String {
        return when (raw.trim().lowercase()) {
            "news", "business", "weather" -> "News"
            "movies", "classic" -> "Movies"
            "entertainment", "series", "comedy", "family" -> "Entertainment"
            "sports", "outdoor", "auto" -> "Sports"
            "music", "relax" -> "Music"
            "kids", "animation" -> "Kids"
            "religious" -> "Devotional"
            "documentary", "education", "science", "culture", "travel", "lifestyle", "cooking" -> "Infotainment"
            else -> "Other"
        }
    }
}
