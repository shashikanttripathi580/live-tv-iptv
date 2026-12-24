package com.iptv.player.data

import android.content.Context

class FavoritesManager(context: Context) {

    private val prefs = context.getSharedPreferences("iptv_favorites", Context.MODE_PRIVATE)

    fun getFavorites(): Set<String> {
        return prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()
    }

    fun toggleFavorite(streamUrl: String): Set<String> {
        val updated = getFavorites().toMutableSet()
        if (!updated.add(streamUrl)) {
            updated.remove(streamUrl)
        }
        prefs.edit().putStringSet(KEY_FAVORITES, updated).apply()
        return updated
    }

    companion object {
        private const val KEY_FAVORITES = "favorite_urls"
    }
}
