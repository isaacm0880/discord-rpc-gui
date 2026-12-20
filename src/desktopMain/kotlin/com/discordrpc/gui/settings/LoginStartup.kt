package com.discordrpc.gui.settings

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Registers the packaged Linux launcher with the user's desktop session. */
internal object LoginStartup {
    val supported: Boolean get() = System.getProperty("os.name").startsWith("Linux") && launcher() != null
    val enabled: Boolean get() = supported && Files.isRegularFile(entry())

    fun setEnabled(enabled: Boolean) {
        val entry = entry()
        if (!enabled) {
            Files.deleteIfExists(entry)
            return
        }

        val executable = launcher() ?: throw IOException("Launch the installed app or AppImage to enable startup.")
        Files.createDirectories(entry.parent)
        val temporary = Files.createTempFile(entry.parent, "discord-rpc-gui-", ".tmp")
        try {
            // Desktop entry strings are unescaped before the Exec quoting rules are applied.
            val quoted = executable.toString()
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
                .replace("`", "\\`")
                .replace("%", "%%")
                .replace("\\", "\\\\")
            Files.writeString(temporary, """
                [Desktop Entry]
                Type=Application
                Name=Discord RPC GUI
                Exec=/usr/bin/env "$quoted" --autostart
                Terminal=false
            """.trimIndent() + "\n")
            Files.move(temporary, entry, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun launcher(): Path? {
        val command = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }
            ?: ProcessHandle.current().info().command().orElse(null)?.takeIf {
                Path.of(it).fileName.toString() == "DiscordRPCGUI"
            }
        return command?.let { Path.of(it) }?.takeIf {
            it.isAbsolute && Files.isExecutable(it) && it.toString().none(Char::isISOControl)
        }
    }

    private fun entry(): Path {
        val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { Path.of(it).isAbsolute }
            ?: Path.of(System.getProperty("user.home"), ".config").toString()
        return Path.of(config, "autostart", "discord-rpc-gui.desktop")
    }
}
