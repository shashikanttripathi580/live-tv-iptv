package com.iptv.player

import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.iptv.player.ui.ChannelListScreen
import com.iptv.player.ui.IPTVTheme
import com.iptv.player.ui.MainViewModel
import com.iptv.player.ui.PlayerScreen
import com.iptv.player.ui.UpdateDialog

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var isInPipMode by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.parseColor("#161B22")),
            navigationBarStyle = SystemBarStyle.dark(Color.parseColor("#0D1117"))
        )
        setContent {
            IPTVTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val currentChannel = state.currentChannel

                if (currentChannel != null) {
                    PlayerScreen(
                        channel = currentChannel,
                        upNextChannels = state.filteredChannels.take(80),
                        isFavorite = state.favorites.contains(currentChannel.streamUrl),
                        isInPipMode = isInPipMode,
                        onEnterPip = { enterPip() },
                        onToggleFavorite = { viewModel.toggleFavorite(currentChannel) },
                        onSelectChannel = { viewModel.openChannel(it) },
                        onPrevious = { viewModel.playPreviousChannel() },
                        onNext = { viewModel.playNextChannel() },
                        onBack = { viewModel.closePlayer() }
                    )
                } else {
                    ChannelListScreen(
                        state = state,
                        onSelectLanguage = { viewModel.selectLanguage(it) },
                        onSelectCategory = { viewModel.selectCategory(it) },
                        onSearchQueryChange = { viewModel.updateSearchQuery(it) },
                        onToggleFavorite = { viewModel.toggleFavorite(it) },
                        onChannelClick = { viewModel.openChannel(it) },
                        onRefresh = { viewModel.loadChannels(forceRefresh = true) },
                        onOpenUpdates = { viewModel.openUpdateDialog() }
                    )
                }

                UpdateDialog(
                    state = state.updateState,
                    onCheckUpdates = { viewModel.checkForUpdates(it) },
                    onDownloadAndInstall = { viewModel.downloadAndInstallUpdate(it) },
                    onOpenInstallSettings = { viewModel.openInstallSettings() },
                    onDismiss = { viewModel.closeUpdateDialog() }
                )
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (viewModel.uiState.value.currentChannel != null) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
    }

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }
    }
}
