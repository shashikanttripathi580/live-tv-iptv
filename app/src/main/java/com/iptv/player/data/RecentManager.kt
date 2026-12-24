package com.iptv.player.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class RecentManager(context: Context) {

    private val prefs = context.getSharedPreferences("iptv_recent", Context.MODE_PRIVATE)

    fun getRecentChannels(): List<Channel> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val langsArr = obj.optJSONArray("languages")
                    val langs = buildSet {
                        if (langsArr != null) {
                            for (j in 0 until langsArr.length()) {
                                val l = langsArr.optString(j)
                                if (l.isNotBlank()) add(l)
                            }
                        }
                    }
                    val url = obj.optString("streamUrl")
                    if (url.isNotBlank()) {
                        add(
                            Channel(
                                id = obj.optString("id", url.hashCode().toString()),
                                name = obj.optString("name", "Channel"),
                                logoUrl = obj.optString("logoUrl").ifBlank { null },
                                group = obj.optString("group", "General"),
                                languages = langs,
                                streamUrl = url,
                                httpReferrer = obj.optString("httpReferrer").ifBlank { null },
                                httpUserAgent = obj.optString("httpUserAgent").ifBlank { null }
                            )
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun recordWatched(channel: Channel): List<Channel> {
        val current = getRecentChannels().filterNot { it.streamUrl == channel.streamUrl }
        val updated = (listOf(channel) + current).take(MAX_RECENT)
        val arr = JSONArray()
        for (ch in updated) {
            val obj = JSONObject().apply {
                put("id", ch.id)
                put("name", ch.name)
                put("logoUrl", ch.logoUrl ?: "")
                put("group", ch.group)
                put("languages", JSONArray(ch.languages.toList()))
                put("streamUrl", ch.streamUrl)
                put("httpReferrer", ch.httpReferrer ?: "")
                put("httpUserAgent", ch.httpUserAgent ?: "")
            }
            arr.put(obj)
        }
        prefs.edit().putString(KEY_RECENT, arr.toString()).apply()
        return updated
    }

    companion object {
        private const val KEY_RECENT = "recent_channels_json"
        private const val MAX_RECENT = 15
    }
}
