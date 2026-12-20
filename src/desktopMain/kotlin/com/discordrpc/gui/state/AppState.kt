package com.discordrpc.gui.state

import com.discordrpc.gui.process.ProcessInfo
import com.discordrpc.gui.rpc.RpcMode
import com.discordrpc.gui.settings.AppRpcSettings
import java.net.URI

data class AppState(
    // Connection
    val rpcMode: RpcMode = RpcMode.LOCAL,  // default to local (arRPC) — no token needed
    val isConnected: Boolean = false,
    val isConnecting: Boolean = false,
    val token: String = "",                // Discord user token (Gateway mode only)
    val statusMessage: String = "Disconnected",

    // Theming
    val activeThemeId: String = "PlushAmber",
    val customThemeHex: String = "",

    val startOnLogin: Boolean = false,
    val startupSettingError: String? = null,
    val closeToTray: Boolean = true,
    val autoSwitchProfiles: Boolean = false,
    val autoSwitchArmed: Boolean = false,
    val activeAutoProfile: String? = null,

    // Process selection
    val runningProcesses: List<ProcessInfo> = emptyList(),
    val selectedProcess: ProcessInfo? = null,
    val savedSettings: AppRpcSettings? = null,
    val isNewProcess: Boolean = false,
    val processSearchQuery: String = "",
    val isEditingSettings: Boolean = false,
    val isSavingSettings: Boolean = false,
    val settingsSaveError: String? = null,
    val isLoadingProcesses: Boolean = false,

    // Activity fields
    val activityName: String = "",         // the title shown on Discord (e.g. "Playing Heroic")
    val activityType: Int = 0,             // 0=Playing, 1=Streaming, 2=Listening, 3=Watching, 5=Competing
    val applicationId: String = "",        // optional — for rich presence assets from Dev Portal
    val details: String = "",
    val state: String = "",
    val largeImageKey: String = "",
    val largeImageText: String = "",
    val smallImageKey: String = "",
    val smallImageText: String = "",
    val startTimestampStr: String = "",
    val endTimestampStr: String = "",
    val partyId: String = "",
    val partySizeStr: String = "",
    val partyMaxStr: String = "",
    val matchSecret: String = "",
    val joinSecret: String = "",
    val spectateSecret: String = "",
    val button1Label: String = "",
    val button1Url: String = "",
    val button2Label: String = "",
    val button2Url: String = "",

    // Advanced section toggle states
    val timestampsEnabled: Boolean = false,
    val partySecretsEnabled: Boolean = false,
    val buttonsEnabled: Boolean = false
) {
    val startTimestamp: Long? get() = startTimestampStr.trim().toLongOrNull()
    val endTimestamp: Long? get() = endTimestampStr.trim().toLongOrNull()
    val partySize: Int? get() = partySizeStr.toIntOrNull()
    val partyMax: Int? get() = partyMaxStr.toIntOrNull()

    val configurationError: String?
        get() {
            if (applicationId.isNotBlank() && !applicationId.trim().matches(Regex("[0-9]{17,20}"))) {
                return "Enter the numeric Application ID from the Discord Developer Portal."
            }
            if (timestampsEnabled) {
                if (startTimestampStr.isNotBlank() && (startTimestamp ?: 0L) !in 1L..9_999_999_999L ||
                    endTimestampStr.isNotBlank() && (endTimestamp ?: 0L) !in 1L..9_999_999_999L
                ) {
                    return "Enter timestamps in Unix seconds, or leave the fields blank."
                }
            }
            if (buttonsEnabled) {
                val buttons = listOf(button1Label to button1Url, button2Label to button2Url)
                for ((index, button) in buttons.withIndex()) {
                    val (label, url) = button
                    if (label.isBlank() && url.isBlank()) continue
                    val uri = runCatching { URI(url) }.getOrNull()
                    if (label.isBlank() || label.length > 32 || url.length > 512 ||
                        uri?.scheme?.lowercase() !in listOf("https", "http") || uri?.host.isNullOrBlank()
                    ) {
                        return "Button ${index + 1} needs a label (1–32 characters) and an HTTP or HTTPS URL (up to 512 characters)."
                    }
                }
            }
            return null
        }

    val filteredProcesses: List<ProcessInfo>
        get() = if (processSearchQuery.isBlank()) {
            runningProcesses
        } else {
            runningProcesses.filter {
                it.name.contains(processSearchQuery, ignoreCase = true) ||
                (it.desktopName?.contains(processSearchQuery, ignoreCase = true) == true)
            }
        }

    /**
     * Live comparison: returns true if any editable field differs from savedSettings.
     * Used to decide whether to show the "Save" button.
     */
    val hasUnsavedChanges: Boolean
        get() {
            val saved = savedSettings ?: return true // new process = always unsaved
            return activityName != (saved.displayName.ifBlank { selectedProcess?.displayName ?: "" }) ||
                    activityType != saved.activityType ||
                    applicationId != saved.clientId ||
                    details != saved.details ||
                    state != saved.state ||
                    largeImageKey != saved.largeImageKey ||
                    largeImageText != saved.largeImageText ||
                    smallImageKey != saved.smallImageKey ||
                    smallImageText != saved.smallImageText ||
                    startTimestampStr != saved.startTimestamp ||
                    endTimestampStr != saved.endTimestamp ||
                    matchSecret != saved.matchSecret ||
                    joinSecret != saved.joinSecret ||
                    button1Label != saved.button1Label ||
                    button1Url != saved.button1Url ||
                    button2Label != saved.button2Label ||
                    button2Url != saved.button2Url ||
                    timestampsEnabled != saved.timestampsEnabled ||
                    partySecretsEnabled != saved.partySecretsEnabled ||
                    buttonsEnabled != saved.buttonsEnabled
        }

    companion object {
        val ACTIVITY_TYPES = listOf(
            0 to "Playing",
            1 to "Streaming",
            2 to "Listening",
            3 to "Watching",
            5 to "Competing"
        )
    }
}
