package com.discordrpc.gui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Null while the tray host is registering, false if the desktop has no native tray host. */
@Composable
internal fun LinuxTray(
    connectionActive: Boolean,
    onShow: () -> Unit,
    onToggleCloseToTray: () -> Unit,
    onToggleConnection: () -> Unit,
    onQuit: () -> Unit
): Boolean? {
    var available by remember { mutableStateOf<Boolean?>(null) }
    val actions by rememberUpdatedState(
        mapOf("show" to onShow, "toggle" to onToggleCloseToTray, "connection" to onToggleConnection, "quit" to onQuit)
    )
    var helper by remember { mutableStateOf<Process?>(null) }
    LaunchedEffect(helper, connectionActive) {
        val process = helper ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            try {
                process.outputStream.write(if (connectionActive) 49 else 48)
                process.outputStream.flush()
            } catch (error: IOException) {
                System.err.println("Could not update the Linux tray menu: ${error.message}")
            }
        }
    }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        val directory = try {
            Files.createTempDirectory("discord-rpc-tray-")
        } catch (error: IOException) {
            null
        }
        val binary = directory?.resolve("desktop_tray")
        val icon = directory?.resolve("icon.argb")
        val process = try {
            val loader = TrayResources::class.java
            if (binary == null || icon == null) throw IOException("Temporary tray files unavailable")
            val executable = loader.getResourceAsStream("/bin/linux/desktop_tray")
                ?: throw IOException("Native tray helper unavailable")
            executable.use { Files.copy(it, binary) }
            if (!binary.toFile().setExecutable(true)) throw IOException("Cannot execute native tray helper")
            val image = ImageIO.read(loader.getResource("/logo.png"))
            val scaled = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
            val graphics = scaled.createGraphics()
            try {
                graphics.drawImage(image, 0, 0, 32, 32, null)
            } finally {
                graphics.dispose()
            }
            val pixels = ByteBuffer.allocate(32 * 32 * 4)
            scaled.getRGB(0, 0, 32, 32, null, 0, 32).forEach { pixels.putInt(it) }
            Files.write(icon, pixels.array())
            ProcessBuilder(binary.toString(), icon.toString()).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        } catch (error: IOException) {
            null
        }
        helper = process
        if (process == null) available = false
        val job = process?.let {
            scope.launch {
                try {
                    it.inputStream.bufferedReader().use { reader ->
                        while (true) {
                            val action = withContext(Dispatchers.IO) { reader.readLine() } ?: break
                            if (action == "ready") available = true else actions[action]?.invoke()
                        }
                    }
                } catch (error: IOException) {
                    System.err.println("Linux tray connection closed: ${error.message}")
                } finally {
                    available = false
                }
            }
        }
        onDispose {
            process?.destroy()
            job?.cancel()
            listOfNotNull(binary, icon, directory).forEach { runCatching { Files.deleteIfExists(it) } }
        }
    }
    return available
}

private object TrayResources
