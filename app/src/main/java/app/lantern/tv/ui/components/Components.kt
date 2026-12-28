package app.lantern.tv.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import coil3.compose.AsyncImage

private val TileShape = RoundedCornerShape(10.dp)

/**
 * Requests focus once the target is on screen. A freshly composed node can take a few frames to
 * attach, and asking too early is silently ignored, so this retries until [hasFocus] is true.
 */
suspend fun FocusRequester.requestWhenReady(hasFocus: () -> Boolean) {
    repeat(20) {
        withFrameNanos { }
        if (hasFocus()) return
        runCatching { requestFocus() }
    }
}

/**
 * The app's one clickable building block, so focus always looks the same. TVs use the Compose for TV
 * surface; touch devices use a standard clickable, which also handles attached keyboards.
 */
@Composable
fun FocusTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = TileShape,
    containerColor: Color = Palette.Surface,
    focusedContainerColor: Color = Palette.SurfaceRaised,
    contentColor: Color = Palette.Text,
    focusedContentColor: Color = Palette.Text,
    focusedScale: Float = 1.04f,
    content: @Composable BoxScope.() -> Unit,
) {
    if (!LocalDeviceLayout.current.isTv) {
        TouchTile(onClick, modifier, enabled, shape, containerColor, contentColor, content)
        return
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            contentColor = contentColor,
            focusedContainerColor = focusedContainerColor,
            focusedContentColor = focusedContentColor,
            pressedContainerColor = focusedContainerColor,
            pressedContentColor = focusedContentColor,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = focusedScale),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(BorderStroke(3.dp, Palette.Accent), shape = shape),
        ),
        content = content,
    )
}

@Composable
private fun TouchTile(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    shape: Shape,
    containerColor: Color,
    contentColor: Color,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val outline = if (focused) Modifier.border(2.dp, Palette.Accent, shape) else Modifier
    Box(
        modifier
            .alpha(if (!enabled) 0.4f else if (pressed) 0.7f else 1f)
            .clip(shape)
            .background(containerColor)
            .then(outline)
            .clickable(interactionSource = interactions, indication = null, enabled = enabled, onClick = onClick),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) { content() }
    }
}

/** Artwork with a titled placeholder, used while loading and for titles that have no image. */
@Composable
fun Artwork(url: String?, title: String, modifier: Modifier = Modifier) {
    Box(
        modifier.background(Brush.linearGradient(listOf(Color(0xFF4A3A24), Color(0xFF24211D)))),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            title,
            modifier = Modifier.padding(10.dp),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            color = Palette.Text,
        )
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
fun MediaCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 112.dp,
    aspectRatio: Float = 2f / 3f,
    subtitle: String? = null,
    progress: Float? = null,
) {
    Column(Modifier.width(width)) {
        FocusTile(
            onClick = onClick,
            modifier = modifier.fillMaxWidth().aspectRatio(aspectRatio),
            focusedScale = 1.08f,
        ) {
            Artwork(imageUrl, title, Modifier.fillMaxSize())
            if (progress != null) {
                ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(8.dp))
            }
        }
        Text(
            title,
            modifier = Modifier.padding(top = 10.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = Palette.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp) {
    val shape = RoundedCornerShape(50)
    Box(modifier.fillMaxWidth().height(height).background(Color.White.copy(alpha = 0.3f), shape)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(Palette.Accent, shape))
    }
}

@Composable
fun TvButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
) {
    FocusTile(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        containerColor = Palette.SurfaceRaised,
        contentColor = if (selected) Palette.Accent else Palette.Text,
        focusedContainerColor = Palette.Accent,
        focusedContentColor = Palette.OnAccent,
    ) {
        Row(
            // Fingers need a taller target than a remote does.
            Modifier
                .heightIn(min = if (LocalDeviceLayout.current.isTv) 0.dp else 48.dp)
                .padding(horizontal = 18.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

/**
 * A text field that behaves on a remote: moving over it only highlights it, and pressing OK opens
 * the keyboard. A plain text field would pop the keyboard up every time focus passed through.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    tileFocus: FocusRequester = remember { FocusRequester() },
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
) {
    var editing by remember { mutableStateOf(false) }
    var returnFocus by remember { mutableStateOf(false) }
    var tileFocused by remember { mutableStateOf(false) }

    if (editing) {
        val fieldFocus = remember { FocusRequester() }
        var fieldFocused by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { fieldFocus.requestWhenReady { fieldFocused } }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = modifier
                .focusRequester(fieldFocus)
                .onFocusChanged {
                    if (it.isFocused) fieldFocused = true else if (fieldFocused) editing = false
                },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction,
                autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onAny = {
                returnFocus = true
                editing = false
                onSubmit()
            }),
            decorationBox = { field ->
                Box(
                    Modifier
                        .background(Palette.Accent, TileShape)
                        .padding(3.dp)
                        .background(Palette.SurfaceRaised, RoundedCornerShape(8.dp))
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                ) {
                    if (value.isEmpty()) Text(placeholder, color = Palette.TextMuted)
                    field()
                }
            },
        )
    } else {
        LaunchedEffect(returnFocus) {
            if (returnFocus) {
                tileFocus.requestWhenReady { tileFocused }
                returnFocus = false
            }
        }
        FocusTile(
            onClick = { editing = true },
            modifier = modifier.focusRequester(tileFocus).onFocusChanged { tileFocused = it.isFocused },
            focusedScale = 1f,
        ) {
            Text(
                value.ifEmpty { placeholder },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyLarge,
                color = if (value.isEmpty()) Palette.TextMuted else Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun Message(title: String, detail: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(detail, style = MaterialTheme.typography.bodyLarge, color = Palette.TextMuted)
        action()
    }
}
