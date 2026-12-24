package com.iptv.player.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ChannelRepository(private val context: Context) {

    companion object {
        const val PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.m3u"
        const val LANGUAGE_PLAYLIST_URL = "https://iptv-org.github.io/iptv/index.language.m3u"
        private const val CACHE_FILE_NAME = "playlist_cache.m3u"
        private const val LANG_CACHE_FILE_NAME = "playlist_lang_cache.m3u"
        private const val CACHE_MAX_AGE_MS = 6 * 60 * 60 * 1000L // 6 hours
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun loadChannels(forceRefresh: Boolean = false): List<Channel> = withContext(Dispatchers.IO) {
        coroutineScope {
            val mainDeferred = async {
                val file = ensurePlaylistFile(PLAYLIST_URL, CACHE_FILE_NAME, forceRefresh)
                file.inputStream().use { M3uParser.parse(it) }
            }
            val langDeferred = async {
                runCatching {
                    val file = ensurePlaylistFile(LANGUAGE_PLAYLIST_URL, LANG_CACHE_FILE_NAME, forceRefresh)
                    file.inputStream().use { M3uParser.parseLanguageIndex(it) }
                }.getOrNull()
            }

            val mainChannels = mainDeferred.await()
            val langData = langDeferred.await() ?: return@coroutineScope mainChannels

            val (urlToLanguages, langOnlyChannels) = langData
            val seenUrls = HashSet<String>(mainChannels.size + 512)
            val merged = ArrayList<Channel>(mainChannels.size + 512)

            for (ch in mainChannels) {
                seenUrls.add(ch.streamUrl)
                val langs = urlToLanguages[ch.streamUrl]?.toSet() ?: emptySet()
                merged.add(ch.copy(languages = langs))
            }

            for (ch in langOnlyChannels) {
                if (seenUrls.add(ch.streamUrl)) {
                    val langs = urlToLanguages[ch.streamUrl]?.toSet() ?: emptySet()
                    merged.add(ch.copy(group = M3uParser.normalizeCategory(ch.group), languages = langs))
                }
            }

            merged
        }
    }

    private fun ensurePlaylistFile(url: String, cacheFileName: String, forceRefresh: Boolean): File {
        val cacheFile = File(context.cacheDir, cacheFileName)
        val isCacheValid = cacheFile.exists() &&
            cacheFile.length() > 0 &&
            (System.currentTimeMillis() - cacheFile.lastModified() < CACHE_MAX_AGE_MS)

        if (!forceRefresh && isCacheValid) {
            return cacheFile
        }

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "IPTVPlayerAndroid/1.0")
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Server returned HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("Empty playlist response")
                val tempFile = File(context.cacheDir, "$cacheFileName.tmp")
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (tempFile.length() > 0) {
                    tempFile.renameTo(cacheFile)
                }
            }
            cacheFile
        } catch (e: Exception) {
            if (cacheFile.exists() && cacheFile.length() > 0) {
                cacheFile
            } else {
                throw e
            }
        }
    }
}
