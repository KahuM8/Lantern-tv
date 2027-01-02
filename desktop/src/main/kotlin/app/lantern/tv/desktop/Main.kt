package app.lantern.tv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DefaultWindowExceptionHandlerFactory
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.lantern.tv.desktop.player.MusicPlayerScreen
import app.lantern.tv.desktop.player.VideoPlayerScreen
import app.lantern.tv.desktop.ui.BrowseScreen
import app.lantern.tv.desktop.ui.DetailScreen
import app.lantern.tv.desktop.ui.LanternTheme
import app.lantern.tv.desktop.ui.LocalViewModelStores
import app.lantern.tv.desktop.ui.MusicScreen
import app.lantern.tv.desktop.ui.Palette
import app.lantern.tv.desktop.ui.SearchScreen
import app.lantern.tv.desktop.ui.SettingsScreen
import app.lantern.tv.desktop.ui.ViewModelStores
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.player.MusicPlayRequest
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.crossfade
import org.jetbrains.skia.Image

fun main() {
    // The video is drawn by VLC in a native window. Menus and dialogs must be real windows too,
    // or they'd open behind the video.
    System.setProperty("compose.layers.type", "WINDOW")
    // An installed app has no console, so write crashes somewhere they can be found.
    Thread.setDefaultUncaughtExceptionHandler { thread, error -> logCrash(thread.name, error) }
    runApp()
}

private fun logCrash(where: String, error: Throwable) {
    runCatching {
        java.io.File(app.lantern.tv.data.db.AppDirs.data, "crash.log")
            .appendText("${java.time.Instant.now()} [$where]\n${error.stackTraceToString()}\n")
    }
    error.printStackTrace()
}

/** Compose catches errors inside the window itself and only shows their message, so log the details first. */
@OptIn(ExperimentalComposeUiApi::class)
private val loggingExceptionHandler = WindowExceptionHandlerFactory { window ->
    WindowExceptionHandler { error ->
        logCrash("window", error)
        DefaultWindowExceptionHandlerFactory.exceptionHandler(window).onException(error)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun runApp() = application {
    val container = remember { AppContainer() }
    val windowState = rememberWindowState(size = DpSize(1360.dp, 860.dp))
    val keys = remember { KeyDispatcher() }
    val icon = remember {
        Thread.currentThread().contextClassLoader.getResourceAsStream("lantern.png")?.use {
            BitmapPainter(Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap())
        }
    }

    CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides loggingExceptionHandler) {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Lantern",
            icon = icon,
            state = windowState,
            onPreviewKeyEvent = { keys.handler?.invoke(it) ?: false },
        ) {
            val window = remember {
                WindowControls(
                    isFullscreen = { windowState.placement == WindowPlacement.Fullscreen },
                    setFullscreen = { full ->
                        windowState.placement = if (full) WindowPlacement.Fullscreen else WindowPlacement.Floating
                    },
                )
            }
            CompositionLocalProvider(LocalWindowControls provides window, LocalKeys provides keys) {
                LanternApp(container)
            }
        }
    }
}

/** Lets the player screen take over the keyboard while it's open. */
class KeyDispatcher {
    var handler: ((KeyEvent) -> Boolean)? = null
}

class WindowControls(val isFullscreen: () -> Boolean, val setFullscreen: (Boolean) -> Unit) {
    fun toggleFullscreen() = setFullscreen(!isFullscreen())
}

val LocalWindowControls = staticCompositionLocalOf<WindowControls> { error("No window") }
val LocalKeys = staticCompositionLocalOf { KeyDispatcher() }

enum class Tab(val label: String, val symbol: String) {
    HOME("Home", "⌂"),
    MOVIES("Movies", "🎬"),
    SERIES("Series", "📺"),
    ANIME("Anime", "✦"),
    MUSIC("Music", "♪"),
    SEARCH("Search", "⌕"),
    SETTINGS("Settings", "⚙"),
}

/** Everything the user can navigate to. [id] keys the screen's view models. */
sealed class Screen(val id: String) {
    data object Main : Screen("main")
    class Detail(val ref: TitleRef, serial: Int) : Screen("detail-$serial")
    class Player(val request: PlaybackRequest, serial: Int) : Screen("player-$serial")
    class Music(val request: MusicPlayRequest, serial: Int) : Screen("music-$serial")
}

class Navigator(private val stores: ViewModelStores) {
    val stack = mutableStateListOf<Screen>(Screen.Main)
    var tab by mutableStateOf(Tab.HOME)
    private var serial = 0

    val current: Screen get() = stack.last()

    fun openTitle(ref: TitleRef) = stack.add(Screen.Detail(ref, ++serial))
    fun play(request: PlaybackRequest) = stack.add(Screen.Player(request, ++serial))
    fun playMusic(request: MusicPlayRequest) = stack.add(Screen.Music(request, ++serial))

    fun back() {
        if (stack.size <= 1) return
        val popped = stack.removeAt(stack.lastIndex)
        stores.clear(popped.id)
    }

    fun goToTab(newTab: Tab) {
        while (stack.size > 1) back()
        tab = newTab
    }
}

@Composable
fun LanternApp(container: AppContainer) {
    setSingletonImageLoaderFactory { context ->
        // Artwork is cached in memory only, so no downloaded content builds up on disk.
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.okHttp })) }
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(true)
            .build()
    }
    val stores = remember { ViewModelStores() }
    val nav = remember { Navigator(stores) }
    val catalog by container.catalog.collectAsState()
    val generation = System.identityHashCode(catalog)
    // A new TMDB key makes a new catalog: drop view models that were built on the old one.
    LaunchedEffect(generation) {
        stores.clearWhere { (it.startsWith("browse-") || it.startsWith("search-")) && !it.endsWith("-$generation") }
    }

    LanternTheme {
        CompositionLocalProvider(LocalViewModelStores provides stores) {
            Surface(color = Palette.Background, modifier = Modifier.fillMaxSize()) {
                when (val screen = nav.current) {
                    Screen.Main -> Row(Modifier.fillMaxSize()) {
                        Sidebar(nav.tab, onSelect = nav::goToTab)
                        Box(Modifier.fillMaxSize()) {
                            // Catalog view models are keyed on the catalog, so a new TMDB key reloads them.
                            when (val tab = nav.tab) {
                                Tab.HOME, Tab.MOVIES, Tab.SERIES, Tab.ANIME -> BrowseScreen(
                                    section = tab.section(),
                                    storeKey = "browse-${tab.name}-$generation",
                                    container = container,
                                    catalog = catalog,
                                    onOpen = nav::openTitle,
                                    onResume = { entry -> nav.openTitle(entry.ref) },
                                )
                                Tab.MUSIC -> MusicScreen(container, onPlay = nav::playMusic)
                                Tab.SEARCH -> SearchScreen("search-$generation", catalog, onOpen = nav::openTitle)
                                Tab.SETTINGS -> SettingsScreen(container)
                            }
                        }
                    }
                    is Screen.Detail -> DetailScreen(
                        ref = screen.ref,
                        storeKey = screen.id,
                        container = container,
                        catalog = catalog,
                        onBack = nav::back,
                        onPlay = nav::play,
                    )
                    is Screen.Player -> VideoPlayerScreen(screen.request, container, onBack = nav::back)
                    is Screen.Music -> MusicPlayerScreen(screen.request, onBack = nav::back)
                }
            }
        }
    }
}

private fun Tab.section(): Section = when (this) {
    Tab.MOVIES -> Section.MOVIES
    Tab.SERIES -> Section.SERIES
    Tab.ANIME -> Section.ANIME
    else -> Section.HOME
}

@Composable
private fun Sidebar(selected: Tab, onSelect: (Tab) -> Unit) {
    Column(
        Modifier.width(200.dp).fillMaxHeight().background(Palette.Surface).padding(vertical = 24.dp, horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            "Lantern",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = Palette.Accent,
            modifier = Modifier.padding(start = 12.dp, bottom = 20.dp),
        )
        Tab.entries.forEach { tab ->
            val isSelected = tab == selected
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) Palette.SurfaceRaised else Palette.Surface)
                    .clickable { onSelect(tab) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Text(tab.symbol, color = if (isSelected) Palette.Accent else Palette.TextMuted)
                }
                Text(
                    tab.label,
                    color = if (isSelected) Palette.Text else Palette.TextMuted,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }
    }
}
