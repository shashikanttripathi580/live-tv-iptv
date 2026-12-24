package com.iptv.player.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.iptv.player.data.Channel
import kotlinx.coroutines.delay

private const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Android) IPTVPlayer/1.4"

private enum class VideoAspectMode(val label: String, val resizeMode: Int) {
    FIT("Fit", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    ZOOM("Zoom", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    FILL("Fill", AspectRatioFrameLayout.RESIZE_MODE_FILL)
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(
    channel: Channel,
    upNextChannels: List<Channel>,
    isFavorite: Boolean,
    isInPipMode: Boolean,
    onEnterPip: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSelectChannel: (Channel) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    var isBuffering by remember { mutableStateOf(true) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    // Pro controls: Lock, Aspect Ratio, Sleep Timer
    var isLocked by remember { mutableStateOf(false) }
    var aspectMode by remember { mutableStateOf(VideoAspectMode.FIT) }
    var sleepSecondsRemaining by remember { mutableIntStateOf(0) }
    var showSleepDialog by remember { mutableStateOf(false) }

    // Auto-skip dead channels
    var autoSkipEnabled by remember { mutableStateOf(true) }
    var skipCountdown by remember { mutableIntStateOf(0) }

    // Video quality state
    var availableHeights by remember { mutableStateOf<List<Int>>(emptyList()) }
    var selectedMaxHeight by remember { mutableStateOf<Int?>(null) }
    var showQualityDialog by remember { mutableStateOf(false) }

    // Swipe gesture / status HUD state
    var hudText by remember { mutableStateOf<String?>(null) }
    var brightnessLevel by remember {
        val current = activity?.window?.attributes?.screenBrightness ?: -1f
        mutableFloatStateOf(if (current in 0f..1f) current else 0.5f)
    }
    var volumeFraction by remember {
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        mutableFloatStateOf(curVol.toFloat() / maxVol)
    }

    val toggleOrientation: () -> Unit = {
        activity?.let { act ->
            act.requestedOrientation = if (isLandscape) {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    val cycleAspectMode: () -> Unit = {
        val values = VideoAspectMode.entries
        aspectMode = values[(aspectMode.ordinal + 1) % values.size]
        hudText = "Aspect: ${aspectMode.label}"
    }

    BackHandler(enabled = !isInPipMode) {
        when {
            isLocked -> hudText = "Screen locked — tap unlock icon"
            isLandscape -> activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else -> onBack()
        }
    }

    val dataSourceFactory = remember {
        DefaultHttpDataSource.Factory()
            .setUserAgent(DEFAULT_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
    }

    val exoPlayer = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
    }

    // Automatically hide system bars in landscape fullscreen and restore in portrait
    LaunchedEffect(isLandscape, isInPipMode) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (isLandscape || isInPipMode) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    // Auto-hide HUD after 1s
    LaunchedEffect(hudText) {
        if (hudText != null) {
            delay(1000)
            hudText = null
        }
    }

    // Sleep timer countdown
    val timerActive = sleepSecondsRemaining > 0
    LaunchedEffect(timerActive) {
        while (sleepSecondsRemaining > 0) {
            delay(1000)
            sleepSecondsRemaining -= 1
        }
        if (timerActive && sleepSecondsRemaining == 0) {
            exoPlayer.pause()
            onBack()
        }
    }

    // Auto-skip countdown when stream fails
    LaunchedEffect(playerError, autoSkipEnabled) {
        if (playerError != null && autoSkipEnabled) {
            for (sec in 3 downTo 1) {
                skipCountdown = sec
                delay(1000)
            }
            skipCountdown = 0
            onNext()
        } else {
            skipCountdown = 0
        }
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playerError = null
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val heights = LinkedHashSet<Int>()
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO && group.isSupported) {
                        for (i in 0 until group.length) {
                            val h = group.getTrackFormat(i).height
                            if (h > 0) heights.add(h)
                        }
                    }
                }
                availableHeights = heights.sortedDescending()
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                playerError = error.localizedMessage ?: "Stream unavailable or offline"
            }
        }
        exoPlayer.addListener(listener)

        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
            activity?.let { act ->
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val lp = act.window.attributes
                lp.screenBrightness = -1f
                act.window.attributes = lp
                WindowCompat.getInsetsController(act.window, act.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Apply per-channel Referrer / User-Agent and start playback
    LaunchedEffect(channel.streamUrl, reloadKey) {
        isBuffering = true
        playerError = null
        availableHeights = emptyList()

        val ua = channel.httpUserAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_USER_AGENT
        dataSourceFactory.setUserAgent(ua)
        val headers = HashMap<String, String>()
        if (!channel.httpReferrer.isNullOrBlank()) {
            headers["Referer"] = channel.httpReferrer
        }
        dataSourceFactory.setDefaultRequestProperties(headers)

        exoPlayer.stop()
        exoPlayer.setMediaItem(MediaItem.fromUri(channel.streamUrl))
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    fun applyQualityConstraint(height: Int?) {
        selectedMaxHeight = height
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
        if (height == null) {
            builder.clearVideoSizeConstraints()
        } else {
            builder.setMaxVideoSize(Int.MAX_VALUE, height)
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    fun formatSleepLabel(seconds: Int): String {
        if (seconds <= 0) return "Sleep Timer"
        val mins = (seconds + 59) / 60
        return "${mins}m left"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(
                if (isLandscape || isInPipMode) Modifier else Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            )
    ) {
        Box(
            modifier = (if (isLandscape || isInPipMode) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            }).then(
                if (isInPipMode || isLocked) {
                    Modifier
                } else {
                    Modifier.pointerInput(Unit) {
                        var isLeftHalf = true
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                isLeftHalf = offset.x < size.width / 2f
                                if (!isLeftHalf) {
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    volumeFraction = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVol
                                }
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                val delta = -dragAmount / (size.height.coerceAtLeast(200) * 0.85f)
                                if (isLeftHalf) {
                                    brightnessLevel = (brightnessLevel + delta).coerceIn(0.05f, 1.0f)
                                    activity?.window?.let { win ->
                                        val lp = win.attributes
                                        lp.screenBrightness = brightnessLevel
                                        win.attributes = lp
                                    }
                                    hudText = "Brightness ${(brightnessLevel * 100).toInt()}%"
                                } else {
                                    volumeFraction = (volumeFraction + delta).coerceIn(0f, 1f)
                                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                    val targetVol = (volumeFraction * maxVol).toInt().coerceIn(0, maxVol)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                                    hudText = "Volume ${(volumeFraction * 100).toInt()}%"
                                }
                            }
                        )
                    }
                }
            )
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = !isInPipMode && !isLocked
                        resizeMode = aspectMode.resizeMode
                        setShowNextButton(false)
                        setShowPreviousButton(false)
                        setFullscreenButtonClickListener {
                            if (!isLocked) toggleOrientation()
                        }
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { playerView ->
                    playerView.useController = !isInPipMode && !isLocked
                    playerView.resizeMode = aspectMode.resizeMode
                },
                modifier = Modifier.fillMaxSize()
            )

            if (isBuffering && playerError == null) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (hudText != null && !isInPipMode) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Text(
                        text = hudText ?: "",
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            if (playerError != null && !isInPipMode && !isLocked) {
                Surface(
                    color = Color.Black.copy(alpha = 0.84f),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Stream couldn't play",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (autoSkipEnabled && skipCountdown > 0) {
                                "Auto-skipping to next channel in ${skipCountdown}s..."
                            } else {
                                playerError ?: ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = { reloadKey++ }) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Retry")
                            }
                            Button(onClick = onNext) {
                                Text("Next")
                            }
                            if (autoSkipEnabled && skipCountdown > 0) {
                                OutlinedButton(onClick = { autoSkipEnabled = false }) {
                                    Text("Cancel", color = Color.White)
                                }
                            }
                        }
                    }
                }
            }

            if (!isInPipMode) {
                if (isLocked) {
                    // Only show compact Unlock button when screen is locked
                    Surface(
                        onClick = {
                            isLocked = false
                            hudText = "Screen Unlocked"
                        },
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Black.copy(alpha = 0.65f),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .then(
                                if (isLandscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
                            )
                            .padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.LockOpen,
                                contentDescription = "Unlock Screen",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Unlock",
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter)
                            .then(
                                if (isLandscape) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                if (isLandscape) {
                                    activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                } else {
                                    onBack()
                                }
                            },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = Color.White
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    isLocked = true
                                    hudText = "Screen Locked"
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = AppIcons.Lock,
                                    contentDescription = "Lock Screen",
                                    tint = Color.White
                                )
                            }

                            IconButton(
                                onClick = cycleAspectMode,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = AppIcons.AspectRatio,
                                    contentDescription = "Aspect Ratio",
                                    tint = if (aspectMode != VideoAspectMode.FIT) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            IconButton(
                                onClick = { showSleepDialog = true },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = AppIcons.Timer,
                                    contentDescription = "Sleep Timer",
                                    tint = if (sleepSecondsRemaining > 0) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White
                                    }
                                )
                            }

                            IconButton(
                                onClick = { showQualityDialog = true },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = AppIcons.Tune,
                                    contentDescription = "Quality",
                                    tint = Color.White
                                )
                            }

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                IconButton(
                                    onClick = onEnterPip,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.45f))
                                ) {
                                    Icon(
                                        imageVector = AppIcons.PictureInPicture,
                                        contentDescription = "Picture in Picture",
                                        tint = Color.White
                                    )
                                }
                            }

                            IconButton(
                                onClick = toggleOrientation,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.45f))
                            ) {
                                Icon(
                                    imageVector = if (isLandscape) AppIcons.FullscreenExit else AppIcons.Fullscreen,
                                    contentDescription = if (isLandscape) "Portrait" else "Landscape",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!isLandscape && !isInPipMode) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = channel.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subtitle = if (channel.languageLabel.isNotEmpty()) {
                                    "${channel.group} • ${channel.languageLabel}"
                                } else {
                                    channel.group
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            IconButton(onClick = onPrevious) {
                                Icon(AppIcons.SkipPrevious, contentDescription = "Previous Channel")
                            }
                            IconButton(onClick = onNext) {
                                Icon(AppIcons.SkipNext, contentDescription = "Next Channel")
                            }
                            IconButton(onClick = onToggleFavorite) {
                                Icon(
                                    imageVector = if (isFavorite) Icons.Filled.Star else AppIcons.StarOutline,
                                    contentDescription = "Favorite",
                                    tint = if (isFavorite) Color(0xFFFFD54F) else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                FilterChip(
                                    selected = autoSkipEnabled,
                                    onClick = { autoSkipEnabled = !autoSkipEnabled },
                                    label = { Text(if (autoSkipEnabled) "Auto-Skip: ON" else "Auto-Skip: OFF") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = selectedMaxHeight != null,
                                    onClick = { showQualityDialog = true },
                                    label = { Text(selectedMaxHeight?.let { "Quality: ${it}p" } ?: "Quality: Auto") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = aspectMode != VideoAspectMode.FIT,
                                    onClick = cycleAspectMode,
                                    label = { Text("Aspect: ${aspectMode.label}") }
                                )
                            }
                            item {
                                FilterChip(
                                    selected = sleepSecondsRemaining > 0,
                                    onClick = { showSleepDialog = true },
                                    label = { Text(formatSleepLabel(sleepSecondsRemaining)) }
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "More Channels",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )

                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(upNextChannels, key = { it.streamUrl }) { item ->
                        val isPlaying = item.streamUrl == channel.streamUrl
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isPlaying) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                )
                                .clickable { onSelectChannel(item) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.LiveTv,
                                contentDescription = null,
                                tint = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isPlaying) FontWeight.Bold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val itemMeta = if (item.languageLabel.isNotEmpty()) {
                                    "${item.group} • ${item.languageLabel}"
                                } else {
                                    item.group
                                }
                                Text(
                                    text = itemMeta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showQualityDialog) {
        val options: List<Int?> = listOf(null) + availableHeights
        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            title = { Text("Video Quality", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    if (availableHeights.isEmpty()) {
                        Text(
                            text = "Only a single stream quality is available for this channel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    options.forEach { height ->
                        val label = height?.let { "${it}p (Max)" } ?: "Auto (Best Available)"
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    applyQualityConstraint(height)
                                    showQualityDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selectedMaxHeight == height,
                                onClick = {
                                    applyQualityConstraint(height)
                                    showQualityDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    if (showSleepDialog) {
        val sleepOptions = listOf(0 to "Off", 15 to "15 minutes", 30 to "30 minutes", 60 to "60 minutes")
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Sleep Timer", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    sleepOptions.forEach { (mins, label) ->
                        val selected = if (mins == 0) sleepSecondsRemaining == 0 else {
                            sleepSecondsRemaining in ((mins - 1) * 60 + 1)..(mins * 60)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    sleepSecondsRemaining = mins * 60
                                    hudText = if (mins == 0) "Sleep Timer Off" else "Sleep Timer: ${mins}m"
                                    showSleepDialog = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    sleepSecondsRemaining = mins * 60
                                    hudText = if (mins == 0) "Sleep Timer Off" else "Sleep Timer: ${mins}m"
                                    showSleepDialog = false
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}
