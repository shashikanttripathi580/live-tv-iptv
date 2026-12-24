package com.iptv.player.data

data class Channel(
    val id: String,
    val name: String,
    val logoUrl: String?,
    val group: String,
    val languages: Set<String> = emptySet(),
    val streamUrl: String,
    val httpReferrer: String? = null,
    val httpUserAgent: String? = null
) {
    val languageLabel: String
        get() = if (languages.isEmpty()) "" else languages.joinToString(", ")
}
