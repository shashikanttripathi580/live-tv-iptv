package com.iptv.player.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.iptv.player.data.Channel
import com.iptv.player.data.ChannelRepository
import com.iptv.player.data.FavoritesManager
import com.iptv.player.data.RecentManager
import com.iptv.player.update.AppUpdateInfo
import com.iptv.player.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MainUiState(
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val allChannels: List<Channel> = emptyList(),
    val filteredChannels: List<Channel> = emptyList(),
    val languages: List<String> = listOf("All"),
    val selectedLanguage: String = "All",
    val categories: List<String> = listOf("All", "Favorites"),
    val selectedCategory: String = "All",
    val searchQuery: String = "",
    val favorites: Set<String> = emptySet(),
    val recentChannels: List<Channel> = emptyList(),
    val currentChannel: Channel? = null,
    val updateState: UpdateUiState = UpdateUiState()
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ChannelRepository(application)
    private val favoritesManager = FavoritesManager(application)
    private val recentManager = RecentManager(application)
    private val appUpdater = AppUpdater(application)

    private val _uiState = MutableStateFlow(
        MainUiState(
            favorites = favoritesManager.getFavorites(),
            recentChannels = recentManager.getRecentChannels(),
            updateState = UpdateUiState(manifestUrl = appUpdater.getManifestUrl())
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    companion object {
        private val CATEGORY_ORDER = listOf(
            "Entertainment",
            "Movies",
            "News",
            "Sports",
            "Music",
            "Kids",
            "Devotional",
            "Infotainment",
            "Other"
        )

        private val PRIORITY_LANGUAGES = listOf(
            "Hindi",
            "English",
            "Punjabi",
            "Tamil",
            "Telugu",
            "Marathi",
            "Bengali",
            "Gujarati",
            "Malayalam",
            "Kannada",
            "Urdu",
            "Bhojpuri"
        )
    }

    init {
        loadChannels(forceRefresh = false)
        checkForUpdatesSilently()
    }

    fun loadChannels(forceRefresh: Boolean = false) {
        if (forceRefresh) {
            checkForUpdatesSilently()
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val channels = repository.loadChannels(forceRefresh)
                val languages = withContext(Dispatchers.Default) {
                    val langCounts = HashMap<String, Int>()
                    for (ch in channels) {
                        for (lang in ch.languages) {
                            langCounts[lang] = (langCounts[lang] ?: 0) + 1
                        }
                    }
                    val priorityPresent = PRIORITY_LANGUAGES.filter { langCounts.containsKey(it) }
                    val remainingLangs = langCounts.entries
                        .filter { it.key !in PRIORITY_LANGUAGES }
                        .sortedByDescending { it.value }
                        .map { it.key }
                    listOf("All") + priorityPresent + remainingLangs
                }

                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        allChannels = channels,
                        languages = languages,
                        categories = computeCategories(channels, state.selectedLanguage)
                    )
                }
                applyFilters()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = e.localizedMessage ?: "Failed to load channels"
                    )
                }
            }
        }
    }

    fun selectLanguage(language: String) {
        _uiState.update { state ->
            val updatedCats = computeCategories(state.allChannels, language)
            val validCategory = if (state.selectedCategory in updatedCats) state.selectedCategory else "All"
            state.copy(
                selectedLanguage = language,
                categories = updatedCats,
                selectedCategory = validCategory
            )
        }
        applyFilters()
    }

    private fun computeCategories(channels: List<Channel>, language: String): List<String> {
        val present = HashSet<String>()
        for (ch in channels) {
            if (language == "All" || ch.languages.contains(language)) {
                present.add(ch.group)
            }
        }
        val ordered = CATEGORY_ORDER.filter { it in present }
        val extras = (present - CATEGORY_ORDER.toSet()).sorted()
        return listOf("All", "Favorites") + ordered + extras
    }

    fun selectCategory(category: String) {
        _uiState.update { it.copy(selectedCategory = category) }
        applyFilters()
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        applyFilters()
    }

    fun toggleFavorite(channel: Channel) {
        val updated = favoritesManager.toggleFavorite(channel.streamUrl)
        _uiState.update { it.copy(favorites = updated) }
        if (_uiState.value.selectedCategory == "Favorites") {
            applyFilters()
        }
    }

    fun openChannel(channel: Channel) {
        val updatedRecent = recentManager.recordWatched(channel)
        _uiState.update {
            it.copy(
                currentChannel = channel,
                recentChannels = updatedRecent
            )
        }
    }

    fun closePlayer() {
        _uiState.update { it.copy(currentChannel = null) }
    }

    fun openUpdateDialog() {
        _uiState.update {
            it.copy(
                updateState = it.updateState.copy(
                    showDialog = true,
                    needsInstallPermission = false,
                    statusMessage = null
                )
            )
        }
    }

    fun closeUpdateDialog() {
        _uiState.update {
            it.copy(updateState = it.updateState.copy(showDialog = false))
        }
    }

    fun checkForUpdates(url: String) {
        val cleanUrl = url.trim()
        appUpdater.saveManifestUrl(cleanUrl)
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        manifestUrl = cleanUrl,
                        isChecking = true,
                        needsInstallPermission = false,
                        statusMessage = null
                    )
                )
            }
            try {
                val info = appUpdater.checkForUpdate(cleanUrl)
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            updateInfo = info,
                            statusMessage = when {
                                info == null -> "Enter a valid version.json or GitHub release URL."
                                !info.isUpdateAvailable -> "You are already on the latest version (v${info.versionName})."
                                else -> null
                            }
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isChecking = false,
                            statusMessage = e.localizedMessage ?: "Failed to check updates"
                        )
                    )
                }
            }
        }
    }

    fun downloadAndInstallUpdate(info: AppUpdateInfo) {
        if (!appUpdater.canInstallPackages()) {
            _uiState.update {
                it.copy(updateState = it.updateState.copy(needsInstallPermission = true))
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    updateState = it.updateState.copy(
                        isDownloading = true,
                        downloadProgress = 0,
                        needsInstallPermission = false,
                        statusMessage = null
                    )
                )
            }
            try {
                val apkFile = appUpdater.downloadApk(info.apkUrl) { pct ->
                    _uiState.update {
                        it.copy(updateState = it.updateState.copy(downloadProgress = pct))
                    }
                }
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            downloadProgress = 100,
                            statusMessage = "Launching Android installer..."
                        )
                    )
                }
                appUpdater.installApk(apkFile)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        updateState = it.updateState.copy(
                            isDownloading = false,
                            statusMessage = e.localizedMessage ?: "Update download failed"
                        )
                    )
                }
            }
        }
    }

    fun openInstallSettings() {
        appUpdater.openInstallPermissionSettings()
        _uiState.update {
            it.copy(updateState = it.updateState.copy(needsInstallPermission = false))
        }
    }

    private fun checkForUpdatesSilently() {
        val url = appUpdater.getManifestUrl()
        if (url.isBlank()) return
        viewModelScope.launch {
            runCatching { appUpdater.checkForUpdate(url) }.getOrNull()?.let { info ->
                if (info.isUpdateAvailable) {
                    _uiState.update {
                        it.copy(
                            updateState = it.updateState.copy(
                                showDialog = true,
                                updateInfo = info
                            )
                        )
                    }
                }
            }
        }
    }

    fun playNextChannel() {
        val state = _uiState.value
        val current = state.currentChannel ?: return
        val list = state.filteredChannels.ifEmpty { state.allChannels }
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.streamUrl == current.streamUrl }
        val nextIdx = if (idx == -1 || idx + 1 >= list.size) 0 else idx + 1
        _uiState.update { it.copy(currentChannel = list[nextIdx]) }
    }

    fun playPreviousChannel() {
        val state = _uiState.value
        val current = state.currentChannel ?: return
        val list = state.filteredChannels.ifEmpty { state.allChannels }
        if (list.isEmpty()) return
        val idx = list.indexOfFirst { it.streamUrl == current.streamUrl }
        val prevIdx = if (idx <= 0) list.size - 1 else idx - 1
        _uiState.update { it.copy(currentChannel = list[prevIdx]) }
    }

    private fun applyFilters() {
        val snapshot = _uiState.value
        viewModelScope.launch {
            val filtered = withContext(Dispatchers.Default) {
                val query = snapshot.searchQuery.trim().lowercase()
                snapshot.allChannels.filter { channel ->
                    val matchesLanguage = snapshot.selectedLanguage == "All" ||
                        channel.languages.contains(snapshot.selectedLanguage)
                    val matchesCategory = when (snapshot.selectedCategory) {
                        "All" -> true
                        "Favorites" -> snapshot.favorites.contains(channel.streamUrl)
                        else -> channel.group == snapshot.selectedCategory
                    }
                    val matchesQuery = query.isEmpty() ||
                        channel.name.lowercase().contains(query) ||
                        channel.group.lowercase().contains(query) ||
                        channel.languages.any { it.lowercase().contains(query) }
                    matchesLanguage && matchesCategory && matchesQuery
                }
            }
            _uiState.update { it.copy(filteredChannels = filtered) }
        }
    }
}
