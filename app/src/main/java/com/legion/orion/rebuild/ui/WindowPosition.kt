package com.legion.orion.rebuild.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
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
    LaunchedEffect(state) {
        snapshotFlow { state.value }.collect { position?.save(key, it) }
    }
    return state
}

@Composable
internal fun windowListState(key: String, ready: Boolean = true): LazyListState {
    val position = LocalWindowPosition.current
    val state = remember(position, key, ready) {
        LazyListState(position?.value("$key.item") ?: 0, position?.value(key) ?: 0)
    }
    LaunchedEffect(state) {
        if (ready) snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .collect { (item, offset) -> position?.save(key, offset, item) }
    }
    return state
}
