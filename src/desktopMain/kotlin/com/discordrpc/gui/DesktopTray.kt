package com.discordrpc.gui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.discordrpc.gui.state.AppState
import java.awt.AWTException
import java.awt.CheckboxMenuItem
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.imageio.ImageIO

@Composable
internal fun DesktopTray(
    state: AppState,
    onShow: () -> Unit,
    onCloseToTray: (Boolean) -> Unit,
    onToggleConnection: () -> Unit,
    onQuit: () -> Unit
): Boolean {
    val connectionActive = state.isConnected || state.isConnecting || state.autoSwitchArmed
    if (System.getProperty("os.name").startsWith("Linux")) {
        when (LinuxTray(connectionActive, onShow, { onCloseToTray(!state.closeToTray) }, onToggleConnection, onQuit)) {
            true -> return true
            null -> return false
            false -> Unit
        }
    }
    return AwtTray(state, onShow, onCloseToTray, onToggleConnection, onQuit)
}

@Composable
private fun AwtTray(
    state: AppState,
    onShow: () -> Unit,
    onCloseToTray: (Boolean) -> Unit,
    onToggleConnection: () -> Unit,
    onQuit: () -> Unit
): Boolean {
    val show by rememberUpdatedState(onShow)
    val changeCloseToTray by rememberUpdatedState(onCloseToTray)
    val toggleConnection by rememberUpdatedState(onToggleConnection)
    val quit by rememberUpdatedState(onQuit)
    var tray by remember { mutableStateOf<TrayIcon?>(null) }
    val closeToTray = remember { CheckboxMenuItem("Close to tray") }
    val connectionItem = remember { MenuItem("Connect") }

    DisposableEffect(Unit) {
        val systemTray = if (SystemTray.isSupported()) SystemTray.getSystemTray() else null
        val icon = systemTray?.let {
            val image = AppState::class.java.getResource("/logo.png")
            image?.let { resource ->
                TrayIcon(ImageIO.read(resource), "Discord RPC GUI").apply {
                    isImageAutoSize = true
                    addActionListener { show() }
                    addMouseListener(object : MouseAdapter() {
                        override fun mouseReleased(event: MouseEvent) {
                            if (event.button == MouseEvent.BUTTON1 && !event.isPopupTrigger) show()
                        }
                    })
                    popupMenu = PopupMenu().apply {
                        add(MenuItem("Show Discord RPC GUI").apply { addActionListener { show() } })
                        add(closeToTray.apply {
                            addItemListener { changeCloseToTray(this.state) }
                        })
                        add(connectionItem.apply { addActionListener { toggleConnection() } })
                        addSeparator()
                        add(MenuItem("Quit").apply { addActionListener { quit() } })
                    }
                }
            }
        }

        if (systemTray != null && icon != null) {
            try {
                systemTray.add(icon)
                tray = icon
            } catch (error: AWTException) {
                System.err.println("System tray unavailable: ${error.message}")
            }
        }
        onDispose {
            if (tray != null) systemTray?.remove(icon)
        }
    }

    SideEffect {
        closeToTray.state = state.closeToTray
        connectionItem.label = if (state.isConnected || state.isConnecting || state.autoSwitchArmed) "Disconnect" else "Connect"
        tray?.toolTip = state.activeAutoProfile?.let { "Discord RPC GUI — $it" } ?: "Discord RPC GUI"
    }

    return tray != null
}
