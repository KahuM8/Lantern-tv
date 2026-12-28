package app.lantern.tv

import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.player.NowPlayingScreen
import app.lantern.tv.player.PlayerScreen
import app.lantern.tv.ui.detail.DetailScreen
import app.lantern.tv.ui.main.MainScreen
import app.lantern.tv.ui.theme.DeviceLayout
import app.lantern.tv.ui.theme.LanternTheme
import kotlinx.serialization.Serializable

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as LanternApp).container
        val isTv = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                LanternTheme(if (isTv) DeviceLayout.Tv else DeviceLayout.Touch) {
                    AppNavigation(rememberNavController(), container)
                }
            }
        }
    }
}

@Serializable
data object MainRoute

@Serializable
data class DetailRoute(val titleKey: String)

@Serializable
data object PlayerRoute

@Serializable
data object MusicPlayerRoute

@Composable
private fun AppNavigation(navController: NavHostController, container: AppContainer) {
    NavHost(navController = navController, startDestination = MainRoute) {
        composable<MainRoute> {
            MainScreen(
                onOpenTitle = { ref -> navController.navigate(DetailRoute(ref.key)) },
                onPlayMusic = { request ->
                    container.pendingMusic = request
                    navController.navigate(MusicPlayerRoute) { launchSingleTop = true }
                },
            )
        }
        composable<DetailRoute> { entry ->
            val ref = TitleRef.parse(entry.toRoute<DetailRoute>().titleKey)
            if (ref != null) {
                DetailScreen(
                    ref = ref,
                    onPlay = { request ->
                        container.pendingPlayback = request
                        navController.navigate(PlayerRoute)
                    },
                )
            }
        }
        composable<PlayerRoute> {
            // Naming the route makes a second exit request harmless.
            PlayerScreen(onExit = { navController.popBackStack<PlayerRoute>(inclusive = true) })
        }
        composable<MusicPlayerRoute> {
            NowPlayingScreen(onExit = { navController.popBackStack<MusicPlayerRoute>(inclusive = true) })
        }
    }
}
