package app.lantern.tv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lantern.tv.data.addon.InstalledAddon
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.db.AppDirs
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.desktop.AppContainer
import app.lantern.tv.desktop.player.Vlc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddonForm(
    val url: String = "",
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
)

/** Same behaviour as the Android SettingsViewModel. */
class SettingsViewModel(private val repository: AddonRepository, private val history: WatchHistory) : ViewModel() {
    val addons: StateFlow<List<InstalledAddon>> =
        repository.addons.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _form = MutableStateFlow(AddonForm())
    val form: StateFlow<AddonForm> = _form.asStateFlow()

    fun setUrl(url: String) = _form.update { it.copy(url = url, message = null) }

    fun addAddon() {
        val current = _form.value
        if (current.busy || current.url.isBlank()) return
        _form.value = current.copy(busy = true, message = "Checking the addon…", isError = false)
        viewModelScope.launch {
            _form.value = try {
                AddonForm(message = "Added ${repository.add(current.url).name}.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                current.copy(busy = false, message = e.userMessage(), isError = true)
            }
        }
    }

    fun toggle(addon: InstalledAddon) {
        viewModelScope.launch { repository.setEnabled(addon, !addon.enabled) }
    }

    fun remove(addon: InstalledAddon) {
        viewModelScope.launch { repository.remove(addon) }
    }

    fun clearHistory() {
        viewModelScope.launch { history.clear() }
    }
}

@Composable
fun SettingsScreen(container: AppContainer) {
    val viewModel = lanternViewModel("settings") { SettingsViewModel(container.addons, container.history) }
    val addons by viewModel.addons.collectAsState()
    val form by viewModel.form.collectAsState()
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current

    var tmdbKey by remember { mutableStateOf(container.settings.current.tmdbApiKey) }
    var tmdbMessage by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(32.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item { Text("Settings", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }

        if (!Vlc.available) {
            item {
                Panel {
                    Text("VLC is needed to play video", style = MaterialTheme.typography.titleMedium, color = Palette.Error)
                    Text(Vlc.MISSING_MESSAGE, color = Palette.TextMuted)
                    PrimaryButton("Get VLC", { uri.openUri(Vlc.DOWNLOAD_URL) })
                }
            }
        }

        item {
            Panel {
                SectionTitle("Addons")
                Text(
                    "Paste an addon's address, the one ending in manifest.json. Lantern asks each enabled addon for streams.",
                    color = Palette.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = form.url,
                        onValueChange = viewModel::setUrl,
                        placeholder = { Text("https://example.com/manifest.json") },
                        singleLine = true,
                        enabled = !form.busy,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { viewModel.addAddon() }),
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton("Add addon", viewModel::addAddon, enabled = !form.busy && form.url.isNotBlank())
                }
                form.message?.let { Text(it, color = if (form.isError) Palette.Error else Palette.TextMuted) }
                if (addons.isEmpty()) {
                    Text("No addons yet.", color = Palette.TextMuted)
                }
            }
        }
        items(addons, key = { it.url.stored }) { addon ->
            AddonRow(addon, onToggle = { viewModel.toggle(addon) }, onRemove = { viewModel.remove(addon) })
        }

        item {
            Panel {
                SectionTitle("Films and series (TMDB)")
                Text(
                    "Without a key, films and series show a few sample titles. A TMDB API key is free from " +
                        "themoviedb.org → Settings → API. Anime works without one. The key stays on this PC.",
                    color = Palette.TextMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = tmdbKey,
                        onValueChange = { tmdbKey = it; tmdbMessage = null },
                        placeholder = { Text("TMDB API key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                    PrimaryButton("Save", {
                        scope.launch {
                            container.setTmdbKey(tmdbKey)
                            tmdbMessage = if (tmdbKey.isBlank()) "Key removed. Showing sample titles." else "Saved. Catalogs reloaded."
                        }
                    })
                    TextButton(onClick = { uri.openUri("https://www.themoviedb.org/settings/api") }) {
                        Text("Get a key", color = Palette.Accent)
                    }
                }
                tmdbMessage?.let { Text(it, color = Palette.TextMuted) }
            }
        }

        item {
            Panel {
                SectionTitle("Watch history")
                Text("Progress is saved on this PC only, in ${AppDirs.data.absolutePath}.", color = Palette.TextMuted)
                if (confirmClear) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PrimaryButton("Yes, clear it", { viewModel.clearHistory(); confirmClear = false })
                        SecondaryButton("Cancel", { confirmClear = false })
                    }
                } else {
                    SecondaryButton("Clear watch history", { confirmClear = true })
                }
            }
        }

        item {
            Text(
                "This product uses the TMDB API but is not endorsed or certified by TMDB. Video playback uses libVLC.",
                color = Palette.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun AddonRow(addon: InstalledAddon, onToggle: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier
            .widthIn(max = 900.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Surface)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(addon.manifest.name, fontWeight = FontWeight.SemiBold)
            Text(
                listOf(addon.url.host, "v${addon.manifest.version}").joinToString("  ·  "),
                color = Palette.TextMuted,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = addon.enabled,
            onCheckedChange = { onToggle() },
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Accent, checkedThumbColor = Palette.OnAccent),
        )
        TextButton(onClick = onRemove) { Text("Remove", color = Palette.Error) }
    }
}
