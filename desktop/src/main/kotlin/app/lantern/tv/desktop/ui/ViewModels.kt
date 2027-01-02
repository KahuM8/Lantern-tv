package app.lantern.tv.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory

/**
 * Keeps each screen's view models alive while the screen is on the back stack, not just while it's
 * showing, so coming back from a title to a row doesn't reload it. A store is cleared when its
 * screen leaves the stack, which cancels that view model's work.
 */
class ViewModelStores {
    private val stores = mutableMapOf<String, ViewModelStore>()

    fun get(key: String): ViewModelStore = stores.getOrPut(key) { ViewModelStore() }

    fun clear(key: String) {
        stores.remove(key)?.clear()
    }

    fun clearWhere(predicate: (String) -> Boolean) {
        stores.keys.filter(predicate).forEach(::clear)
    }
}

val LocalViewModelStores = staticCompositionLocalOf { ViewModelStores() }

@Composable
inline fun <reified T : ViewModel> lanternViewModel(key: String, crossinline create: () -> T): T {
    val stores = LocalViewModelStores.current
    return remember(key) {
        ViewModelProvider.create(stores.get(key), viewModelFactory { initializer { create() } })[T::class]
    }
}
