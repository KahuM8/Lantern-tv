package app.lantern.tv.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.data.addon.AddonOutcome
import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.StreamSource
import app.lantern.tv.ui.components.FocusTile
import app.lantern.tv.ui.components.Message
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette

@Composable
fun StreamPicker(state: PickerState, onDismiss: () -> Unit, onPick: (StreamSource) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalContentColor provides Palette.Text) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
                    .safeDrawingPadding()
                    .padding(LocalDeviceLayout.current.gutter),
                contentAlignment = Alignment.Center,
            ) {
                PickerPanel(state, onDismiss, onPick)
            }
        }
    }
}

@Composable
private fun PickerPanel(state: PickerState, onDismiss: () -> Unit, onPick: (StreamSource) -> Unit) {
    val found = state.outcomes.filterIsInstance<AddonOutcome.Found>()
    val failed = state.outcomes.filterIsInstance<AddonOutcome.Failed>()
    val streams = found.flatMap { outcome -> outcome.streams.mapIndexed { i, s -> "${outcome.order}#$i" to s } }
    // English, Japanese and Korean first, then untagged, then everything else. Within a section the
    // addons' own order and quality sorting are kept, because groupBy preserves order.
    val sections = streams.groupBy { (_, stream) -> stream.audio }.toSortedMap(compareBy { it.ordinal })
    val firstKey = sections.values.firstOrNull()?.firstOrNull()?.first

    // Whichever is on screen first takes focus: the close button, then the first stream to arrive.
    val listFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    var listFocused by remember { mutableStateOf(false) }
    var closeFocused by remember { mutableStateOf(false) }
    LaunchedEffect(streams.isEmpty()) {
        if (streams.isEmpty()) closeFocus.requestWhenReady { closeFocused }
        else listFocus.requestWhenReady { listFocused }
    }

    Column(
        Modifier
            .widthIn(max = 620.dp)
            .fillMaxWidth()
            .heightIn(max = 460.dp)
            .background(Palette.Surface, RoundedCornerShape(18.dp))
            // Swallows taps on the panel itself, which would otherwise count as tapping outside.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (state.searching) "Finding streams…" else "Choose a stream",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        val episode = state.target.episode
        Text(
            state.target.item.title + (episode?.let { "  ·  ${it.code}  ·  ${it.title}" }.orEmpty()),
            color = Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (streams.isNotEmpty()) {
            LazyColumn(
                Modifier.weight(1f, fill = false).onFocusChanged { listFocused = it.hasFocus },
                contentPadding = PaddingValues(6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                sections.forEach { (group, entries) ->
                    // A heading is only worth showing once there's more than one section.
                    if (sections.size > 1) {
                        item(key = "heading-${group.name}") { SectionHeading(group, entries.size) }
                    }
                    items(entries, key = { (key, _) -> key }) { (key, stream) ->
                        StreamRow(
                            stream,
                            onClick = { onPick(stream) },
                            modifier = if (key == firstKey) Modifier.focusRequester(listFocus) else Modifier,
                        )
                    }
                }
            }
        } else if (!state.searching) {
            if (state.hasAddons) {
                Message("No playable streams", "None of your addons returned a direct link for this title.")
            } else {
                Message("No addons yet", "Add a stream addon in Settings, then come back to this title.")
            }
        }

        if (failed.isNotEmpty()) {
            Text(
                failed.joinToString("\n") { "${it.provider}: ${it.message}" },
                style = MaterialTheme.typography.bodySmall,
                color = Palette.Error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val unsupported = found.sumOf { it.unsupported }
        if (unsupported > 0) {
            Text(
                "$unsupported hidden because they aren't direct HTTP links.",
                style = MaterialTheme.typography.bodySmall,
                color = Palette.TextMuted,
            )
        }
        TvButton(
            "Close",
            onClick = onDismiss,
            modifier = Modifier.focusRequester(closeFocus).onFocusChanged { closeFocused = it.isFocused },
        )
    }
}

@Composable
private fun SectionHeading(group: AudioLanguage.Group, count: Int) {
    Text(
        "${group.label}  ·  $count",
        modifier = Modifier.padding(top = 8.dp, start = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = if (group == AudioLanguage.Group.OTHER) Palette.TextMuted else Palette.Accent,
    )
}

@Composable
private fun StreamRow(stream: StreamSource, onClick: () -> Unit, modifier: Modifier) {
    FocusTile(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        containerColor = Palette.SurfaceRaised,
        focusedContainerColor = Palette.SurfaceRaised,
        focusedScale = 1.01f,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stream.quality.label,
                Modifier.width(56.dp),
                style = MaterialTheme.typography.titleSmall,
                color = Palette.Accent,
                textAlign = TextAlign.Center,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    stream.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                stream.detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = Palette.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stream.provider, style = MaterialTheme.typography.labelMedium, color = Palette.TextMuted)
                if (stream.subtitles.isNotEmpty()) {
                    Text(
                        if (stream.subtitles.size == 1) "1 subtitle" else "${stream.subtitles.size} subtitles",
                        style = MaterialTheme.typography.labelMedium,
                        color = Palette.TextMuted,
                    )
                }
            }
        }
    }
}
