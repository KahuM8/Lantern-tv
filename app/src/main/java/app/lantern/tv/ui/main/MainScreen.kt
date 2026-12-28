package app.lantern.tv.ui.main

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import app.lantern.tv.R
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.player.MusicPlayRequest
import app.lantern.tv.ui.browse.BrowseScreen
import app.lantern.tv.ui.components.FocusTile
import app.lantern.tv.ui.music.MusicScreen
import app.lantern.tv.ui.search.SearchScreen
import app.lantern.tv.ui.settings.SettingsScreen
import app.lantern.tv.ui.theme.DeviceLayout
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette

private enum class Tab(val label: String, @DrawableRes val icon: Int, val section: Section? = null) {
    Search("Search", R.drawable.ic_search),
    Home("Home", R.drawable.ic_home, Section.HOME),
    Movies("Films", R.drawable.ic_movie, Section.MOVIES),
    Series("Series", R.drawable.ic_tv, Section.SERIES),
    Anime("Anime", R.drawable.ic_star, Section.ANIME),
    Music("Music", R.drawable.ic_audio),
    Settings("Settings", R.drawable.ic_settings),
}

/** Width of the collapsed rail, reserved so content never sits underneath it. */
private val RailWidth = 80.dp

@Composable
fun MainScreen(onOpenTitle: (TitleRef) -> Unit, onPlayMusic: (MusicPlayRequest) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    // Keeps scroll position and last-focused card per tab.
    val tabStates = rememberSaveableStateHolder()

    BackHandler(enabled = tab != Tab.Home) { tab = Tab.Home }

    val content = @Composable {
        tabStates.SaveableStateProvider(tab.name) {
            val section = tab.section
            when {
                section != null -> BrowseScreen(section, onOpenTitle)
                tab == Tab.Search -> SearchScreen(onOpenTitle)
                tab == Tab.Music -> MusicScreen(onPlayMusic)
                else -> SettingsScreen()
            }
        }
    }
    if (LocalDeviceLayout.current.isTv) {
        TvNavigation(tab, onSelect = { tab = it }, content)
    } else {
        TouchNavigation(tab, onSelect = { tab = it }, content)
    }
}

/** Tabs along the bottom in portrait, and down the side in landscape where height is scarce. */
@Composable
private fun TouchNavigation(tab: Tab, onSelect: (Tab) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        // Measured with the keyboard's space added back, so opening it can't switch the layout.
        val keyboard = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
        if (maxWidth > maxHeight + keyboard) {
            Row(Modifier.fillMaxSize()) {
                Column(
                    Modifier.fillMaxHeight().width(72.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Tab.entries.forEach { TouchTab(it, it == tab, { onSelect(it) }, Modifier.fillMaxWidth()) }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                Row(Modifier.fillMaxWidth().background(Palette.Surface)) {
                    Tab.entries.forEach { TouchTab(it, it == tab, { onSelect(it) }, Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TouchTab(tab: Tab, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color = if (selected) Palette.Accent else Palette.TextMuted
    FocusTile(onClick, modifier, containerColor = Color.Transparent, contentColor = color) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(tab.icon), contentDescription = null)
            Text(tab.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun TvNavigation(tab: Tab, onSelect: (Tab) -> Unit, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    ModalNavigationDrawer(
        scrimBrush = Brush.horizontalGradient(
            listOf(Palette.Background, Palette.Background.copy(alpha = 0.6f)),
        ),
        drawerContent = {
            Column(
                Modifier
                    .fillMaxHeight()
                    .background(Palette.Background.copy(alpha = 0.9f))
                    .padding(horizontal = 12.dp, vertical = DeviceLayout.Tv.vertical)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                Tab.entries.forEach { item ->
                    NavigationDrawerItem(
                        selected = item == tab,
                        onClick = {
                            // A new tab takes focus itself once it has something to focus.
                            if (item == tab) focusManager.moveFocus(FocusDirection.Right) else onSelect(item)
                        },
                        leadingContent = { Icon(painterResource(item.icon), contentDescription = item.label) },
                    ) {
                        Text(item.label)
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(start = RailWidth)) { content() }
    }
}
