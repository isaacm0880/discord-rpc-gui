package com.discordrpc.gui.settings

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Handles loading and saving per-app RPC settings to a JSON file on disk.
 *
 * File location:
 * - Linux:   ~/.config/discord-rpc-gui/app-settings.json
 * - Windows: %APPDATA%/discord-rpc-gui/app-settings.json
 */
class SettingsRepository {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val settingsFile: File by lazy {
        val os = System.getProperty("os.name").lowercase()
        val baseDir = when {
            os.contains("windows") -> {
                val appData = System.getenv("APPDATA") ?: System.getProperty("user.home")
                File(appData, "discord-rpc-gui")
            }
            else -> {
                val configHome = System.getenv("XDG_CONFIG_HOME")
                    ?: "${System.getProperty("user.home")}/.config"
                File(configHome, "discord-rpc-gui")
            }
        }
        baseDir.mkdirs()
        File(baseDir, "app-settings.json")
    }

    /**
     * Load all saved app settings from disk.
     */
    @Synchronized
    fun loadAll(): Map<String, AppRpcSettings> {
        return try {
            if (!settingsFile.exists()) return emptyMap()
            val content = settingsFile.readText()
            if (content.isBlank()) return emptyMap()
            val list = json.decodeFromString<List<AppRpcSettings>>(content)
            list.associateBy { it.processName }
        } catch (t: Throwable) {
            t.printStackTrace()
            emptyMap()
        }
    }

    /**
     * Get saved settings for a specific process name, or null if not found.
     */
    fun getForProcess(processName: String): AppRpcSettings? {
        return loadAll()[processName]
    }

    /**
     * Save or update settings for a specific process.
     */
    @Synchronized
    fun saveForProcess(settings: AppRpcSettings) {
        val allSettings = loadAll().toMutableMap()
        allSettings[settings.processName] = settings
        writeAll(allSettings)
    }

    /**
     * Delete saved settings for a specific process.
     */
    @Synchronized
    fun deleteForProcess(processName: String) {
        val allSettings = loadAll().toMutableMap()
        allSettings.remove(processName)
        writeAll(allSettings)
    }

    private fun writeAll(allSettings: Map<String, AppRpcSettings>) {
        val content = json.encodeToString(allSettings.values.toList())
        val temporary = Files.createTempFile(settingsFile.parentFile.toPath(), "app-settings-", ".json")
        try {
            Files.writeString(temporary, content)
            Files.move(temporary, settingsFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private val globalSettingsFile: File by lazy {
        File(settingsFile.parentFile, "global-settings.json")
    }

    fun loadGlobalSettings(): AppGlobalSettings {
        return try {
            if (!globalSettingsFile.exists()) return AppGlobalSettings()
            val content = globalSettingsFile.readText()
            if (content.isBlank()) return AppGlobalSettings()
            json.decodeFromString<AppGlobalSettings>(content)
        } catch (t: Throwable) {
            t.printStackTrace()
            AppGlobalSettings()
        }
    }

    fun saveGlobalSettings(settings: AppGlobalSettings) {
        try {
            val content = json.encodeToString(settings)
            globalSettingsFile.writeText(content)
        } catch (t: Throwable) {
            t.printStackTrace()
        }
    }
}
