package com.discordrpc.gui

import java.io.Closeable
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Lets the desktop launcher restore a tray session even when the tray host drops click events. */
internal class WindowActivation private constructor(
    private val channel: FileChannel,
    private val request: Path
) : Closeable {
    fun consumeRequest(): Boolean = Files.deleteIfExists(request)

    override fun close() = channel.close()

    companion object {
        fun acquire(restoreExisting: Boolean = true): WindowActivation? {
            val runtimePath = System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }
                ?: System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                ?: System.getProperty("user.home")
            val directory = Path.of(runtimePath, ".discord-rpc-gui")
            Files.createDirectories(directory)
            val request = directory.resolve("show-window")
            val channel = FileChannel.open(directory.resolve("instance.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            var ownsLock = false
            try {
                ownsLock = channel.tryLock() != null
                if (ownsLock) return WindowActivation(channel, request)
                if (restoreExisting) Files.write(request, byteArrayOf())
                return null
            } finally {
                if (!ownsLock) channel.close()
            }
        }
    }
}
