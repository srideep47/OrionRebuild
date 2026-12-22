package com.legion.orion.rebuild.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.legion.orion.rebuild.shell.ShellStore

internal class WindowPosition(private val store: ShellStore, private val id: String) {
    fun value(key: String): Int? = store.state.value.windows.firstOrNull { it.id == id }
        ?.ui?.get("scroll.$key")?.toIntOrNull()

    fun save(key: String, offset: Int, item: Int? = null) {
        val values = mutableMapOf("scroll.$key" to offset.toString())
        if (item != null) values["scroll.$key.item"] = item.toString()
        store.windows.saveView(id, offset, values)
    }
}

internal val LocalWindowPosition = staticCompositionLocalOf<WindowPosition?> { null }

@Composable
internal fun windowScrollState(key: String): ScrollState {
    val position = LocalWindowPosition.current
    val state = remember(position, key) { ScrollState(position?.value(key)?.coerceAtLeast(0) ?: 0) }
    if (position != null) PersistPosition(state, position, key, { state.isScrollInProgress }) {
        Offset(state.value)
    }
    return state
}

@Composable
internal fun windowListState(key: String, ready: Boolean = true): LazyListState {
    val position = LocalWindowPosition.current
    val state = remember(position, key, ready) {
        LazyListState(position?.value("$key.item") ?: 0, position?.value(key) ?: 0)
    }
    if (position != null && ready) PersistPosition(state, position, key, { state.isScrollInProgress }) {
        Offset(state.firstVisibleItemScrollOffset, state.firstVisibleItemIndex)
    }
    return state
}

private data class Offset(val pixels: Int, val item: Int? = null)

// Publishing a new ShellState per pixel invalidates every observer of the desktop.
// Read only the scrolling flag during a fling. Flush before backgrounding or switching windows.
@Composable
private fun PersistPosition(
    state: Any, position: WindowPosition, key: String, moving: () -> Boolean, read: () -> Offset,
) {
    val commit = remember(state, position, key) {
        var saved = read()
        val write: (Offset) -> Unit = { next ->
            if (next != saved) {
                position.save(key, next.pixels, next.item)
                saved = next
            }
        }
        write
    }
    LaunchedEffect(commit) {
        snapshotFlow { if (moving()) null else read() }.collect { it?.let(commit) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { commit(read()) }
    DisposableEffect(commit) { onDispose { commit(read()) } }
}
