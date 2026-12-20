package com.discordrpc.gui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.DpSize
import com.discordrpc.gui.state.MainViewModel
import com.discordrpc.gui.settings.LoginStartup
import com.discordrpc.gui.rpc.RpcMode
import com.discordrpc.gui.ui.AppTheme
import com.discordrpc.gui.ui.MainScreen

import androidx.compose.ui.res.painterResource
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

fun main(args: Array<String>) {
    val startAtLogin = "--autostart" in args
    if (startAtLogin && !LoginStartup.enabled) return
    val activation = try {
        WindowActivation.acquire(restoreExisting = !startAtLogin) ?: return
    } catch (error: IOException) {
        System.err.println("Window activation unavailable: ${error.message}")
        null
    }

    activation.use { launchApp(it, startAtLogin) }
}

private fun launchApp(activation: WindowActivation?, startAtLogin: Boolean) = application {
    val screenSize = java.awt.Toolkit.getDefaultToolkit().screenSize
    val ratio = if (screenSize.width <= 1920) 0.8 else 0.6
    val w = (screenSize.width * ratio).toInt()
    val h = (screenSize.height * ratio).toInt()
    
    val viewModel = remember { MainViewModel() }
    val state by viewModel.state.collectAsState()
    var windowVisible by remember { mutableStateOf(!startAtLogin) }
    var quitting by remember { mutableStateOf(false) }
    var restoreRequest by remember { mutableIntStateOf(0) }
    val showWindow = {
        if (!quitting) {
            windowVisible = true
            restoreRequest++
        }
    }
    LaunchedEffect(activation) {
        if (activation == null) return@LaunchedEffect
        while (isActive) {
            try {
                if (activation.consumeRequest()) showWindow()
            } catch (error: IOException) {
                System.err.println("Window activation stopped: ${error.message}")
                break
            }
            delay(350)
        }
    }
    val quit = {
        if (!quitting) {
            quitting = true
            viewModel.disconnect(::exitApplication)
        }
    }
    val trayAvailable = DesktopTray(
        state = state,
        onShow = showWindow,
        onCloseToTray = viewModel::setCloseToTray,
        onToggleConnection = {
            val current = viewModel.state.value
            when {
                current.isConnected || current.isConnecting || current.autoSwitchArmed -> viewModel.disconnect()
                current.rpcMode == RpcMode.GATEWAY && current.token.isBlank() -> showWindow()
                else -> viewModel.connect()
            }
        },
        onQuit = quit
    )
    LaunchedEffect(startAtLogin) {
        if (startAtLogin) viewModel.connectAtLogin()
    }
    LaunchedEffect(trayAvailable, startAtLogin) {
        if (startAtLogin && !trayAvailable && !windowVisible) {
            delay(4_000)
            showWindow()
        }
    }
    val closeWindow = {
        if (state.closeToTray && trayAvailable) windowVisible = false else quit()
    }

    val windowState = rememberWindowState(size = DpSize(w.dp, h.dp))
    if (!windowVisible) return@application

    Window(
        onCloseRequest = closeWindow,
        title = "Discord RPC GUI",
        state = windowState,
        transparent = true,
        undecorated = true,
        icon = painterResource("logo.png")
    ) {
        window.minimumSize = java.awt.Dimension(w, h)
        LaunchedEffect(restoreRequest) {
            window.extendedState = window.extendedState and java.awt.Frame.ICONIFIED.inv()
            window.toFront()
            window.requestFocus()
        }

        val colors = when (state.activeThemeId) {
            "PlushAmber" -> com.discordrpc.gui.theme.ThemeEngine.PlushAmber
            "ObsidianViolet" -> com.discordrpc.gui.theme.ThemeEngine.ObsidianViolet
            "DiscordBlurple" -> com.discordrpc.gui.theme.ThemeEngine.DiscordBlurple
            "NeonCyber" -> com.discordrpc.gui.theme.ThemeEngine.NeonCyber
            "CrimsonForge" -> com.discordrpc.gui.theme.ThemeEngine.CrimsonForge
            "Custom" -> {
                try {
                    val hex = state.customThemeHex.removePrefix("#")
                    val color = androidx.compose.ui.graphics.Color(hex.toLong(16) or 0xFF000000)
                    com.discordrpc.gui.theme.ThemeEngine.generateTheme(color)
                } catch (e: Exception) {
                    com.discordrpc.gui.theme.ThemeEngine.PlushAmber
                }
            }
            else -> com.discordrpc.gui.theme.ThemeEngine.PlushAmber
        }

        AppTheme(colors = colors) {
            MainScreen(viewModel, onClose = closeWindow)
        }
    }
}
