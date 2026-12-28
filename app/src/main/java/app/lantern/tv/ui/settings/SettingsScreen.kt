package app.lantern.tv.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.lantern.tv.BuildConfig
import app.lantern.tv.LocalAppContainer
import app.lantern.tv.data.addon.InstalledAddon
import app.lantern.tv.data.db.AddonRepository
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.ui.components.TvButton
import app.lantern.tv.ui.components.TvTextField
import app.lantern.tv.ui.components.requestWhenReady
import app.lantern.tv.ui.theme.LocalDeviceLayout
import app.lantern.tv.ui.theme.Palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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

class SettingsViewModel(private val repository: AddonRepository, private val history: WatchHistory) : ViewModel() {
    val addons: StateFlow<List<InstalledAddon>> =
        repository.addons.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _form = MutableStateFlow(AddonForm())
    val form: StateFlow<AddonForm> = _form.asStateFlow()

    fun setUrl(url: String) = _form.update { it.copy(url = url, message = null) }

    fun addAddon() {
        val current = _form.value
        if (current.busy) return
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
fun SettingsScreen() {
    val container = LocalAppContainer.current
    val layout = LocalDeviceLayout.current
    val viewModel = viewModel<SettingsViewModel>(
        factory = viewModelFactory { initializer { SettingsViewModel(container.addons, container.history) } },
    )
    val addons by viewModel.addons.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()

    val fieldFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { fieldFocus.requestWhenReady { hasFocus } }

    LazyColumn(
        Modifier.fillMaxSize().onFocusChanged { hasFocus = it.hasFocus },
        contentPadding = PaddingValues(
            start = layout.gutter, end = layout.horizontal, top = layout.vertical, bottom = layout.vertical,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Heading("Stream addons")
            Text(
                "Addons are web services that supply stream links for the titles you open. " +
                    "Add only ones you trust and have the right to use.",
                color = Palette.TextMuted,
                modifier = Modifier.widthIn(max = 600.dp),
            )
        }
        item {
            SideBySideOnTv { fieldModifier ->
                TvTextField(
                    value = form.url,
                    onValueChange = viewModel::setUrl,
                    placeholder = "https://example.com/manifest.json",
                    onSubmit = viewModel::addAddon,
                    modifier = fieldModifier,
                    tileFocus = fieldFocus,
                    keyboardType = KeyboardType.Uri,
                )
                TvButton("Add addon", onClick = viewModel::addAddon)
            }
            form.message?.let {
                Text(
                    it,
                    color = if (form.isError) Palette.Error else Palette.TextMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        items(addons, key = { it.url.stored }) { addon ->
            AddonRow(addon, onToggle = { viewModel.toggle(addon) }, onRemove = { viewModel.remove(addon) })
        }
        item {
            Heading("Watch history", Modifier.padding(top = 20.dp))
            ConfirmButton("Clear watch history", "Press again to clear", onConfirm = viewModel::clearHistory)
        }
        item {
            Heading("About", Modifier.padding(top = 20.dp))
            val source = if (container.hasTmdbKey) {
                "Film and series details come from TMDB. This product uses the TMDB API but is not " +
                    "endorsed or certified by TMDB."
            } else {
                "No TMDB key is set, so films and series show the bundled samples."
            }
            Text(
                "Lantern ${BuildConfig.VERSION_NAME}. $source Anime details come from MyAnimeList through " +
                    "the unofficial Tenrai API. No ads, analytics or tracking.",
                color = Palette.TextMuted,
                modifier = Modifier.widthIn(max = 600.dp),
            )
        }
    }
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(bottom = 6.dp),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
    )
}

/** A text field with a button beside it, or below it on narrow touch screens. */
@Composable
private fun SideBySideOnTv(content: @Composable (fieldModifier: Modifier) -> Unit) {
    if (LocalDeviceLayout.current.isTv) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            content(Modifier.width(500.dp))
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content(Modifier.widthIn(max = 500.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun AddonRow(addon: InstalledAddon, onToggle: () -> Unit, onRemove: () -> Unit) {
    val panel = Modifier
        .fillMaxWidth()
        .background(Palette.Surface, RoundedCornerShape(12.dp))
        .padding(horizontal = 18.dp, vertical = 12.dp)
    val buttons = @Composable {
        TvButton(if (addon.enabled) "On" else "Off", onClick = onToggle, selected = addon.enabled)
        ConfirmButton("Remove", "Press again to remove", onConfirm = onRemove)
    }
    if (LocalDeviceLayout.current.isTv) {
        Row(
            panel,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AddonName(addon, Modifier.weight(1f))
            buttons()
        }
    } else {
        Column(panel, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AddonName(addon, Modifier)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
        }
    }
}

@Composable
private fun AddonName(addon: InstalledAddon, modifier: Modifier) {
    Column(modifier) {
        Text(
            listOf(addon.manifest.name, addon.manifest.version).filter { it.isNotEmpty() }.joinToString("  "),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Only the host: the full address may contain a personal token, and TVs are shared screens.
        Text(
            addon.url.host,
            style = MaterialTheme.typography.bodySmall,
            color = Palette.TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Destructive actions need a second press; waiting or moving away cancels. */
@Composable
private fun ConfirmButton(label: String, confirmLabel: String, onConfirm: () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(4_000)
            armed = false
        }
    }
    TvButton(
        if (armed) confirmLabel else label,
        onClick = {
            if (armed) onConfirm()
            armed = !armed
        },
        modifier = Modifier.onFocusChanged { if (!it.isFocused) armed = false },
    )
}
