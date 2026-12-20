package dev.mahim.marchix

import androidx.compose.runtime.*
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDraggableArea
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    val state = rememberWindowState(size = DpSize(1360.dp, 860.dp))
    Window(
        onCloseRequest = ::exitApplication,
        state = state,
        title = "MArchix",
        undecorated = true,
        transparent = true,
        resizable = true
    ) {
        FileExplorerScreen(
            windowState = state,
            onClose = ::exitApplication,
            titleBar = { content ->
                WindowDraggableArea { content() }
            }
        )
    }
}
