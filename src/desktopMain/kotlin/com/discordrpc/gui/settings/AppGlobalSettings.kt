package com.discordrpc.gui.settings

import kotlinx.serialization.Serializable

@Serializable
data class AppGlobalSettings(
    val themeId: String = "PlushAmber",
    val customThemeHex: String = "",
    val closeToTray: Boolean = true,
    val autoSwitchProfiles: Boolean = false,
    val connectionMethod: String = "LOCAL",
    val lastProfileName: String? = null
)
