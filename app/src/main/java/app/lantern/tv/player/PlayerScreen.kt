package app.lantern.tv.player

import android.content.pm.ActivityInfo
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.PlaybackRequest
import app.lantern.tv.R
import app.lantern.tv.domain.formatTime
import app.lantern.tv.ui.components.FocusTile
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.ProgressLine
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.TvTextField
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import kotlinx.coroutines.delay

private const val CONTROLS_TIMEOUT_MS = 5_000L
private const val SEEK_FEEDBACK_MS = 1_500L

private enum class Overlay { None, Controls, Audio, Subtitles }

@Composable
fun PlayerScreen(onExit: () -> Unit) {
    val container = LocalAppContainer.current
    val request = remember { container.pendingPlayback }
    if (request == null) {
        // The process was restarted while playing; stream links aren't kept, so go back a step.
        LaunchedEffect(Unit) { onExit() }
        return
    }
    PlayerContent(request, onExit)
}

@Composable
private fun PlayerContent(request: PlaybackRequest, onExit: () -> Unit) {
    val container = LocalAppContainer.current
    val appContext = LocalContext.current.applicationContext
    val viewModel = viewModel<PlayerViewModel>(
        factory = viewModelFactory {
            initializer {
                PlayerViewModel(
                    appContext, container.okHttp, request, container.history, container.http, container.appScope,
                )
            }
        },
    )
    val isTv = LocalDeviceLayout.current.isTv
    if (!isTv) FullScreenLandscape()

    val state by viewModel.state.collectAsStateWithLifecycle()
    val hasError = state.error != null

    var overlay by remember { mutableStateOf(Overlay.None) }
    var interactions by remember { mutableIntStateOf(0) }
    var seekFeedback by remember { mutableIntStateOf(0) }
    var seekFeedbackVisible by remember { mutableStateOf(false) }
    // When a key press changes the overlay, its release must not reach the newly focused button.
    var heldKey by remember { mutableStateOf<Key?>(null) }

    val rootFocus = remember { FocusRequester() }
    var rootFocused by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onBackground() }

    LaunchedEffect(state.ended) { if (state.ended) onExit() }

    LaunchedEffect(overlay, hasError) {
        if (overlay == Overlay.None && !hasError) rootFocus.requestWhenReady { rootFocused }
    }
    LaunchedEffect(overlay, interactions, state.isPlaying) {
        if (overlay == Overlay.Controls && state.isPlaying) {
            delay(CONTROLS_TIMEOUT_MS)
            overlay = Overlay.None
        }
    }
    LaunchedEffect(seekFeedback) {
        if (seekFeedback > 0) {
            seekFeedbackVisible = true
            delay(SEEK_FEEDBACK_MS)
            seekFeedbackVisible = false
        }
    }

    BackHandler(enabled = overlay != Overlay.None && !hasError) {
        overlay = if (overlay == Overlay.Controls) Overlay.None else Overlay.Controls
    }

    fun seek(deltaMs: Long) {
        viewModel.seekBy(deltaMs)
        seekFeedback++
    }

    /** Handles keys with nothing on screen, plus dedicated media keys at any time. */
    fun handleKeyDown(key: Key): Boolean {
        when (key) {
            Key.MediaPlayPause -> { viewModel.togglePlay(); return true }
            Key.MediaPlay -> { viewModel.setPlaying(true); return true }
            Key.MediaPause -> { viewModel.setPlaying(false); return true }
            Key.MediaRewind -> { seek(-SEEK_STEP_MS); return true }
            Key.MediaFastForward -> { seek(SEEK_STEP_MS); return true }
        }
        if (overlay != Overlay.None) return false
        when (key) {
            Key.DirectionLeft -> seek(-SEEK_STEP_MS)
            Key.DirectionRight -> seek(SEEK_STEP_MS)
            Key.DirectionUp, Key.DirectionDown -> overlay = Overlay.Controls
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                viewModel.togglePlay()
                overlay = Overlay.Controls
            }
            else -> return false
        }
        return true
    }

    fun onKey(event: KeyEvent): Boolean {
        if (hasError) return false
        interactions++
        if (event.type == KeyEventType.KeyUp) {
            val wasOurs = event.key == heldKey
            if (wasOurs) heldKey = null
            return wasOurs
        }
        // Auto-repeat from holding OK would otherwise press the button that just appeared.
        if (event.key == heldKey && overlay != Overlay.None) return true
        val handled = handleKeyDown(event.key)
        if (handled) heldKey = event.key
        return handled
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent(::onKey)
            .focusRequester(rootFocus)
            .onFocusChanged { rootFocused = it.isFocused }
            // Focusable only while nothing else is, so the D-pad can't wander onto the background.
            .focusable(enabled = overlay == Overlay.None && !hasError),
    ) {
        VideoSurface(viewModel.player, keepScreenOn = state.isPlaying || state.isBuffering)

        if (!isTv) {
            // Sits above the video so the platform view can't intercept touches.
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { seek(if (it.x < size.width / 2) -SEEK_STEP_MS else SEEK_STEP_MS) },
                        onTap = { overlay = if (overlay == Overlay.None) Overlay.Controls else Overlay.None },
                    )
                },
            )
        }

        if (state.isBuffering && !hasError) {
            Text("Loading…", Modifier.align(Alignment.Center), style = MaterialTheme.typography.titleMedium)
        }

        AnimatedVisibility(
            visible = !hasError && (overlay == Overlay.Controls || (overlay == Overlay.None && seekFeedbackVisible)),
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            ControlsBar(
                state = state,
                player = viewModel.player,
                showButtons = overlay == Overlay.Controls,
                // Counting each action restarts the timer that hides the controls.
                onSeek = {
                    interactions++
                    viewModel.seekBy(it)
                },
                onSeekTo = {
                    interactions++
                    viewModel.seekToFraction(it)
                },
                onScrub = { interactions++ },
                onTogglePlay = {
                    interactions++
                    viewModel.togglePlay()
                },
                onOpen = { overlay = it },
            )
        }

        if (!isTv && !hasError && overlay == Overlay.Controls) {
            TvButton(
                "Close",
                onClick = onExit,
                modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(16.dp),
            )
        }

        when {
            hasError -> ErrorPanel(state.error.orEmpty(), onRetry = viewModel::retry, onExit = onExit)
            overlay == Overlay.Audio -> TrackPanel("Audio", state.audio, onSelect = viewModel::selectTrack)
            overlay == Overlay.Subtitles -> TrackPanel(
                "Subtitles",
                state.subtitles,
                onSelect = viewModel::selectTrack,
                onOff = viewModel::turnSubtitlesOff,
                footer = { SubtitleLoader(state.subtitleStatus, viewModel::loadSubtitle) },
            )
        }
    }
}

/** Phones: turn sideways and hide the system bars while the player is open, then restore both. */
@Composable
private fun FullScreenLandscape() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val previous = activity.requestedOrientation
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity.requestedOrientation = previous
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurface(player: Player, keepScreenOn: Boolean) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            // Used only as a video and subtitle surface; all controls are drawn in Compose.
            PlayerView(context).apply {
                useController = false
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                this.player = player
            }
        },
        update = { it.keepScreenOn = keepScreenOn },
        onRelease = { it.player = null },
    )
}

@Composable
private fun ControlsBar(
    state: PlayerUiState,
    player: Player,
    showButtons: Boolean,
    onSeek: (Long) -> Unit,
    onSeekTo: (Float) -> Unit,
    onScrub: () -> Unit,
    onTogglePlay: () -> Unit,
    onOpen: (Overlay) -> Unit,
) {
    val layout = LocalDeviceLayout.current
    val playFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(showButtons) { if (showButtons) playFocus.requestWhenReady { hasFocus } }

    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = layout.horizontal, end = layout.horizontal, top = 60.dp, bottom = layout.vertical)
            .onFocusChanged { hasFocus = it.hasFocus },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showButtons) {
            Text(state.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            state.subtitle?.let { Text(it, color = Palette.TextMuted) }
        }
        Timeline(player, state.canSeek, interactive = showButtons, onSeek, onSeekTo, onScrub)
        if (showButtons) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvButton("−10s", { onSeek(-SEEK_STEP_MS) }, icon = R.drawable.ic_rewind, enabled = state.canSeek)
                TvButton(
                    if (state.playWhenReady) "Pause" else "Play",
                    onTogglePlay,
                    Modifier.focusRequester(playFocus),
                    icon = if (state.playWhenReady) R.drawable.ic_pause else R.drawable.ic_play,
                )
                TvButton("+10s", { onSeek(SEEK_STEP_MS) }, icon = R.drawable.ic_forward, enabled = state.canSeek)
                Spacer(Modifier.weight(1f))
                TvButton("Audio", { onOpen(Overlay.Audio) }, icon = R.drawable.ic_audio)
                TvButton("Subtitles", { onOpen(Overlay.Subtitles) }, icon = R.drawable.ic_subtitles)
            }
        }
    }
}

/** Seek bar. Left and right move through the video while it has focus; touch can tap or drag it. */
@Composable
private fun Timeline(
    player: Player,
    canSeek: Boolean,
    interactive: Boolean,
    onSeek: (Long) -> Unit,
    onSeekTo: (Float) -> Unit,
    onScrub: () -> Unit,
) {
    // The gesture handlers outlive a recomposition, so they need the latest callbacks.
    val currentOnSeekTo by rememberUpdatedState(onSeekTo)
    val currentOnScrub by rememberUpdatedState(onScrub)
    // Where the finger is while dragging. The video only seeks on release.
    var scrub by remember { mutableStateOf<Float?>(null) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
            delay(200)
        }
    }
    var focused by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        val shownPosition = scrub?.let { (it * duration).toLong() } ?: position
        Text(formatTime(shownPosition), style = MaterialTheme.typography.labelLarge)
        Box(
            Modifier
                .weight(1f)
                .height(if (LocalDeviceLayout.current.isTv) 24.dp else 48.dp)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { event ->
                    val delta = when (event.key) {
                        Key.DirectionLeft -> -SEEK_STEP_MS
                        Key.DirectionRight -> SEEK_STEP_MS
                        else -> return@onKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) onSeek(delta)
                    true
                }
                .pointerInput(interactive && canSeek) {
                    if (interactive && canSeek) {
                        detectTapGestures { currentOnSeekTo(it.x / size.width) }
                    }
                }
                .pointerInput(interactive && canSeek) {
                    if (interactive && canSeek) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                scrub?.let(currentOnSeekTo)
                                scrub = null
                            },
                            onDragCancel = { scrub = null },
                        ) { change, _ ->
                            change.consume()
                            scrub = (change.position.x / size.width).coerceIn(0f, 1f)
                            currentOnScrub()
                        }
                    }
                }
                .focusable(enabled = interactive && canSeek),
            contentAlignment = Alignment.Center,
        ) {
            ProgressLine(
                fraction = scrub ?: if (duration > 0) position.toFloat() / duration else 0f,
                height = if (focused || scrub != null) 10.dp else 5.dp,
            )
        }
        Text(if (duration > 0) formatTime(duration) else "Live", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun BoxScope.TrackPanel(
    title: String,
    options: List<TrackOption>,
    onSelect: (TrackOption) -> Unit,
    onOff: (() -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val entryFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entryFocus.requestWhenReady { hasFocus } }
    val offOffset = if (onOff != null) 1 else 0
    val selected = options.indexOfFirst { it.selected }
    // Start on the active choice. "Off" is row 0 when present.
    val entryRow = remember { if (selected >= 0) selected + offOffset else 0 }

    Column(
        Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .width(400.dp)
            .background(Palette.Background.copy(alpha = 0.95f))
            // Taps on the panel shouldn't fall through to the video and close it.
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = LocalDeviceLayout.current.vertical)
            .onFocusChanged { hasFocus = it.hasFocus },
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        LazyColumn(
            Modifier.weight(1f, fill = false),
            contentPadding = PaddingValues(6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onOff != null) {
                item(key = "off") {
                    TrackRow("Off", selected < 0, onOff, entryFocus.takeIf { entryRow == 0 })
                }
            }
            itemsIndexed(options, key = { _, option -> "${option.group}-${option.track}" }) { index, option ->
                TrackRow(
                    option.label,
                    option.selected,
                    onClick = { onSelect(option) },
                    focusRequester = entryFocus.takeIf { index + offOffset == entryRow },
                )
            }
            // Scrolls with the list, so it stays reachable on short phone screens.
            if (footer != null) item(key = "footer") { footer() }
        }
        if (options.isEmpty() && onOff == null) {
            // Something must hold focus, or the Back key would be the only one that responds.
            Text("This stream has no selectable audio tracks.", color = Palette.TextMuted)
            Box(Modifier.focusRequester(entryFocus).focusable())
        }
    }
}

@Composable
private fun TrackRow(label: String, selected: Boolean, onClick: () -> Unit, focusRequester: FocusRequester?) {
    FocusTile(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        focusedScale = 1.01f,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
            Text(label, Modifier.weight(1f), color = if (selected) Palette.Accent else Palette.Text)
            if (selected) Text("✓", color = Palette.Accent)
        }
    }
}

@Composable
private fun SubtitleLoader(status: String?, onLoad: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Load SRT or VTT from the web", style = MaterialTheme.typography.titleSmall)
        TvTextField(
            value = url,
            onValueChange = { url = it },
            placeholder = "https://…/subtitles.srt",
            onSubmit = { onLoad(url) },
            modifier = Modifier.fillMaxWidth(),
            keyboardType = KeyboardType.Uri,
        )
        TvButton("Load subtitles", onClick = { onLoad(url) })
        status?.let { Text(it, color = Palette.TextMuted, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ErrorPanel(message: String, onRetry: () -> Unit, onExit: () -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestWhenReady { focused } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.8f)), contentAlignment = Alignment.Center) {
        Message("Can't play this stream", message, Modifier.padding(16.dp).widthIn(max = 520.dp)) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvButton(
                    "Choose another stream",
                    onClick = onExit,
                    modifier = Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
                )
                TvButton("Try again", onClick = onRetry)
            }
        }
    }
}
