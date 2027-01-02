package app.lantern.tv.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import org.junit.Test

/**
 * Clicks through the main screens at 125% display scaling, the Windows default on many laptops,
 * so layout errors show up here instead of on someone's PC. Uses the bundled sample titles.
 */
@OptIn(ExperimentalTestApi::class)
class UiSmokeTest {

    private fun runApp(test: androidx.compose.ui.test.ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(width = 1700, height = 1075) {
            val container = AppContainer()
            setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(1.25f),
                    LocalWindowControls provides WindowControls(isFullscreen = { false }, setFullscreen = {}),
                ) {
                    LanternApp(container)
                }
            }
            test()
        }

    private fun androidx.compose.ui.test.ComposeUiTest.waitForText(text: String, substring: Boolean = false) =
        waitUntil(timeoutMillis = 20_000) {
            onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

    private fun androidx.compose.ui.test.ComposeUiTest.click(text: String, substring: Boolean = false) {
        waitForText(text, substring)
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true)[0].performClick()
        waitForIdle()
    }

    @Test
    fun filmOpensAndListsStreams() = runApp {
        click("Big Buck Bunny")
        click("Play", substring = true)
        waitForText("Pick a stream")
        waitForText("DASH", substring = true)
        onNodeWithText("Pick a stream").assertExists()
    }

    @Test
    fun seriesOpensWithEpisodes() = runApp {
        click("Open Film Night")
        waitForText("S1 E1", substring = true)
        click("S1 E1", substring = true)
        waitForText("Pick a stream")
    }

    @Test
    fun everyTabOpens() = runApp {
        for (tab in listOf("Movies", "Series", "Anime", "Music", "Search", "Settings", "Home")) {
            click(tab)
        }
        waitForText("Open films")
    }
}
