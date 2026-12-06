package com.discordrpc.gui.state

import com.discordrpc.gui.process.ProcessDetector
import com.discordrpc.gui.process.ProcessInfo
import com.discordrpc.gui.rpc.DiscordRpcService
import com.discordrpc.gui.rpc.GatewayRpcServiceImpl
import com.discordrpc.gui.rpc.LocalRpcServiceImpl
import com.discordrpc.gui.rpc.NativeIpcRpcServiceImpl
import com.discordrpc.gui.rpc.RpcMode
import com.discordrpc.gui.settings.AppRpcSettings
import com.discordrpc.gui.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(
    private val processDetector: ProcessDetector = ProcessDetector.create(),
    private val settingsRepository: SettingsRepository = SettingsRepository(),
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main)
) {
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state.asStateFlow()

    // Active RPC service — switches based on mode
    private var rpcService: DiscordRpcService = LocalRpcServiceImpl()

    private var connectedApplicationId: String? = null

    private fun AppState.rpcApplicationId(): String? = when (rpcMode) {
        RpcMode.LOCAL -> applicationId.trim().ifBlank { "1045800378228281345" }
        RpcMode.NATIVE_IPC -> applicationId.trim().ifBlank { "835460649798467584" }
        RpcMode.GATEWAY -> null
    }

    init {
        val globalSettings = settingsRepository.loadGlobalSettings()
        _state.value = AppState(
            activeThemeId = globalSettings.themeId,
            customThemeHex = globalSettings.customThemeHex
        )
    }

    fun updateField(updater: (AppState) -> AppState) {
        _state.update(updater)
    }

    fun changeTheme(themeId: String, customHex: String = "") {
        _state.update { it.copy(activeThemeId = themeId, customThemeHex = customHex) }
        coroutineScope.launch(Dispatchers.IO) {
            settingsRepository.saveGlobalSettings(
                com.discordrpc.gui.settings.AppGlobalSettings(themeId = themeId, customThemeHex = customHex)
            )
        }
    }

    // ── Mode Switching ──

    fun switchMode(mode: RpcMode) {
        coroutineScope.launch {
            if (_state.value.isConnecting) return@launch
            // Disconnect current service if connected
            if (_state.value.isConnected) {
                rpcService.disconnect()
            }

            connectedApplicationId = null

            // Create new service for the selected mode
            rpcService = when (mode) {
                RpcMode.LOCAL -> LocalRpcServiceImpl()
                RpcMode.GATEWAY -> GatewayRpcServiceImpl()
                RpcMode.NATIVE_IPC -> NativeIpcRpcServiceImpl()
            }

            _state.update {
                it.copy(
                    rpcMode = mode,
                    isConnected = false,
                    isConnecting = false,
                    statusMessage = "Mode: ${mode.label} — Disconnected"
                )
            }
        }
    }

    // ── Connection ──

    fun connect() {
        coroutineScope.launch {
            val currentState = _state.value

            if (currentState.isConnecting) return@launch
            currentState.configurationError?.let { error ->
                _state.update { it.copy(statusMessage = error) }
                return@launch
            }
            val applicationId = currentState.rpcApplicationId()
            val credential = applicationId ?: currentState.token
            if (credential.isBlank()) {
                _state.update { it.copy(statusMessage = "Token is required for Gateway mode") }
                return@launch
            }

            _state.update { it.copy(isConnecting = true, isConnected = false, statusMessage = "Connecting...") }
            try {
                val success = rpcService.connect(credential)
                connectedApplicationId = applicationId.takeIf { success }
                _state.update {
                    it.copy(
                        isConnected = success,
                        isConnecting = false,
                        statusMessage = if (success) "Connected via ${currentState.rpcMode.label}" else "Connection failed"
                    )
                }
                if (success) updatePresence()
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        isConnected = false,
                        isConnecting = false,
                        statusMessage = "Error: ${t.message}"
                    )
                }
            }
        }
    }

    fun disconnect() {
        coroutineScope.launch {
            if (_state.value.isConnecting) return@launch
            rpcService.disconnect()
            connectedApplicationId = null
            _state.update {
                it.copy(isConnected = false, statusMessage = "Disconnected")
            }
        }
    }

    fun updatePresence() {
        coroutineScope.launch {
            val current = _state.value
            if (current.isConnected) {
                current.configurationError?.let { error ->
                    _state.update { it.copy(statusMessage = error) }
                    return@launch
                }
                if (current.rpcApplicationId() != connectedApplicationId) {
                    connect()
                    return@launch
                }
                try {
                    rpcService.updatePresence(current)
                    _state.update { it.copy(statusMessage = "Presence updated") }
                } catch (t: Throwable) {
                    _state.update { it.copy(statusMessage = "Update failed: ${t.message}") }
                }
            }
        }
    }

    // ── Process Detection ──

    fun refreshProcesses() {
        coroutineScope.launch {
            _state.update { it.copy(isLoadingProcesses = true) }
            val processes = withContext(Dispatchers.IO) {
                processDetector.listProcesses()
            }
            _state.update {
                it.copy(runningProcesses = processes, isLoadingProcesses = false)
            }
        }
    }

    /**
     * When user clicks a process:
     * - Check JSON DB for saved config
     * - If exists: load all fields, set isEditingSettings=false (read-only view)
     * - If not: blank slate, set isNewProcess=true, isEditingSettings=true (editable)
     */
    fun selectProcess(process: ProcessInfo) {
        coroutineScope.launch {
            if (_state.value.isSavingSettings) return@launch
            val saved = withContext(Dispatchers.IO) {
                settingsRepository.getForProcess(process.name)
            }

            if (_state.value.isSavingSettings) return@launch
            if (saved != null) {
                // Existing config — load read-only
                _state.update {
                    it.copy(
                        selectedProcess = process,
                        settingsSaveError = null,
                        savedSettings = saved,
                        isNewProcess = false,
                        isEditingSettings = false,
                        activityName = saved.displayName.ifBlank { process.displayName },
                        activityType = saved.activityType,
                        applicationId = saved.clientId,
                        details = saved.details,
                        state = saved.state,
                        largeImageKey = saved.largeImageKey,
                        largeImageText = saved.largeImageText,
                        smallImageKey = saved.smallImageKey,
                        smallImageText = saved.smallImageText,
                        startTimestampStr = saved.startTimestamp,
                        endTimestampStr = saved.endTimestamp,
                        matchSecret = saved.matchSecret,
                        joinSecret = saved.joinSecret,
                        button1Label = saved.button1Label,
                        button1Url = saved.button1Url,
                        button2Label = saved.button2Label,
                        button2Url = saved.button2Url,
                        timestampsEnabled = saved.timestampsEnabled,
                        partySecretsEnabled = saved.partySecretsEnabled,
                        buttonsEnabled = saved.buttonsEnabled
                    )
                }
            } else {
                // New process — editable blank slate
                _state.update {
                    it.copy(
                        selectedProcess = process,
                        settingsSaveError = null,
                        savedSettings = null,
                        isNewProcess = true,
                        isEditingSettings = true,
                        activityName = process.displayName,
                        activityType = 0,
                        applicationId = "",
                        details = "",
                        state = "",
                        largeImageKey = "",
                        largeImageText = "",
                        smallImageKey = "",
                        smallImageText = "",
                        startTimestampStr = "",
                        endTimestampStr = "",
                        matchSecret = "",
                        joinSecret = "",
                        button1Label = "",
                        button1Url = "",
                        button2Label = "",
                        button2Url = "",
                        timestampsEnabled = false,
                        partySecretsEnabled = false,
                        buttonsEnabled = false
                    )
                }
            }

            if (_state.value.isConnected) updatePresence()
        }
    }

    fun clearProcessSelection() {
        if (_state.value.isSavingSettings) return
        _state.update {
            it.copy(
                selectedProcess = null,
                settingsSaveError = null,
                applicationId = "",
                savedSettings = null,
                isNewProcess = false,
                isEditingSettings = false,
                processSearchQuery = ""
            )
        }
    }

    fun toggleEditSettings() {
        val current = _state.value
        if (current.isSavingSettings) return
        if (current.isEditingSettings) {
            // Cancelling edit — revert to saved values
            val saved = current.savedSettings
            if (saved != null) {
                _state.update {
                    it.copy(
                        isEditingSettings = false,
                        settingsSaveError = null,
                        activityName = saved.displayName.ifBlank { current.selectedProcess?.displayName ?: "" },
                        activityType = saved.activityType,
                        applicationId = saved.clientId,
                        details = saved.details,
                        state = saved.state,
                        largeImageKey = saved.largeImageKey,
                        largeImageText = saved.largeImageText,
                        smallImageKey = saved.smallImageKey,
                        smallImageText = saved.smallImageText,
                        startTimestampStr = saved.startTimestamp,
                        endTimestampStr = saved.endTimestamp,
                        matchSecret = saved.matchSecret,
                        joinSecret = saved.joinSecret,
                        button1Label = saved.button1Label,
                        button1Url = saved.button1Url,
                        button2Label = saved.button2Label,
                        button2Url = saved.button2Url,
                        timestampsEnabled = saved.timestampsEnabled,
                        partySecretsEnabled = saved.partySecretsEnabled,
                        buttonsEnabled = saved.buttonsEnabled
                    )
                }
            } else {
                _state.update { it.copy(isEditingSettings = false) }
            }
        } else {
            _state.update { it.copy(isEditingSettings = true) }
        }
    }

    fun saveCurrentSettings() {
        val currentState = _state.value
        val process = currentState.selectedProcess ?: return
        if (currentState.isSavingSettings || currentState.configurationError != null) return

        val settings = AppRpcSettings(
            processName = process.name,
            displayName = currentState.activityName,
            clientId = currentState.applicationId.trim(),
            activityType = currentState.activityType,
            details = currentState.details,
            state = currentState.state,
            largeImageKey = currentState.largeImageKey,
            largeImageText = currentState.largeImageText,
            smallImageKey = currentState.smallImageKey,
            smallImageText = currentState.smallImageText,
            startTimestamp = currentState.startTimestampStr,
            endTimestamp = currentState.endTimestampStr,
            matchSecret = currentState.matchSecret,
            joinSecret = currentState.joinSecret,
            button1Label = currentState.button1Label,
            button1Url = currentState.button1Url,
            button2Label = currentState.button2Label,
            button2Url = currentState.button2Url,
            timestampsEnabled = currentState.timestampsEnabled,
            partySecretsEnabled = currentState.partySecretsEnabled,
            buttonsEnabled = currentState.buttonsEnabled
        )

        _state.update { it.copy(isSavingSettings = true, settingsSaveError = null) }
        coroutineScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    settingsRepository.saveForProcess(settings)
                }
            } catch (error: java.io.IOException) {
                _state.update { it.copy(isSavingSettings = false, settingsSaveError = "Could not save settings: ${error.message}") }
                return@launch
            }
            _state.update {
                it.copy(
                    isSavingSettings = false,
                    applicationId = settings.clientId,
                    savedSettings = settings,
                    isNewProcess = false,
                    isEditingSettings = false,
                    statusMessage = "Settings saved for ${process.displayName}"
                )
            }
        }
    }
}
