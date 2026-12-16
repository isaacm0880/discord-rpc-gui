package com.discordrpc.gui.state

import com.discordrpc.gui.process.ProcessDetector
import com.discordrpc.gui.process.ProcessInfo
import com.discordrpc.gui.rpc.DiscordRpcService
import com.discordrpc.gui.rpc.GatewayRpcServiceImpl
import com.discordrpc.gui.rpc.LocalRpcServiceImpl
import com.discordrpc.gui.rpc.NativeIpcRpcServiceImpl
import com.discordrpc.gui.rpc.RpcMode
import com.discordrpc.gui.settings.AppGlobalSettings
import com.discordrpc.gui.settings.AppRpcSettings
import com.discordrpc.gui.settings.SettingsRepository
import com.discordrpc.gui.settings.LoginStartup
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(
    private val processDetector: ProcessDetector = ProcessDetector.create(),
    private val settingsRepository: SettingsRepository = SettingsRepository(),
    private val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Main),
    private val createRpcService: (RpcMode) -> DiscordRpcService = { mode ->
        when (mode) {
            RpcMode.LOCAL -> LocalRpcServiceImpl()
            RpcMode.GATEWAY -> GatewayRpcServiceImpl()
            RpcMode.NATIVE_IPC -> NativeIpcRpcServiceImpl()
        }
    }
) {
    private val initialSettings = settingsRepository.loadGlobalSettings()
    private var lastProfileName = initialSettings.lastProfileName
    private val _state = MutableStateFlow(initialSettings.let { settings ->
        AppState(
            rpcMode = RpcMode.entries.firstOrNull { it.name == settings.connectionMethod } ?: RpcMode.LOCAL,
            activeThemeId = settings.themeId,
            customThemeHex = settings.customThemeHex,
            closeToTray = settings.closeToTray,
            startOnLogin = LoginStartup.enabled,
            autoSwitchProfiles = settings.autoSwitchProfiles
        )
    })
    val state: StateFlow<AppState> = _state.asStateFlow()

    // Active RPC service — switches based on mode
    private var rpcService = createRpcService(_state.value.rpcMode)

    private var connectedApplicationId: String? = null
    private val connectionLock = Mutex()
    private var connectJob: Job? = null
    private var autoSwitchJob: Job? = null
    private var autoActivity: AppState? = null
    private val globalSettingsLock = Mutex()


    private fun AppState.rpcApplicationId(): String? = when (rpcMode) {
        RpcMode.LOCAL -> applicationId.trim().ifBlank { "1045800378228281345" }
        RpcMode.NATIVE_IPC -> applicationId.trim().ifBlank { "835460649798467584" }
        RpcMode.GATEWAY -> null
    }

    fun updateField(updater: (AppState) -> AppState) {
        _state.update(updater)
    }

    fun changeTheme(themeId: String, customHex: String = "") {
        _state.update { it.copy(activeThemeId = themeId, customThemeHex = customHex) }
        savePreferences()
    }

    fun setStartOnLogin(enabled: Boolean) {
        try {
            LoginStartup.setEnabled(enabled)
            _state.update { it.copy(startOnLogin = enabled, startupSettingError = null) }
        } catch (error: IOException) {
            _state.update { it.copy(startupSettingError = error.message ?: "Could not update login startup.") }
        }
    }

    fun connectAtLogin() {
        if (connectJob?.isActive == true) return
        connectJob = coroutineScope.launch {
            val profileName = lastProfileName
            val profile = withContext(Dispatchers.IO) {
                profileName?.let(settingsRepository::getForProcess)
            }
            if (profile != null && _state.value.selectedProcess == null) {
                val process = ProcessInfo(0, profile.processName, null)
                _state.update { it.withProfile(process, profile) }
            }
            if (_state.value.rpcMode == RpcMode.GATEWAY && _state.value.token.isBlank()) {
                _state.update { it.copy(statusMessage = "Open the app to enter the Gateway token") }
                return@launch
            }
            if (_state.value.autoSwitchProfiles) {
                startAutoSwitch()
                return@launch
            }

            // Discord may also be starting as part of the desktop session.
            repeat(6) { attempt ->
                val connected = connectionLock.withLock { publish(_state.value) }
                if (connected || _state.value.configurationError != null) return@launch
                if (attempt < 5) {
                    _state.update { it.copy(isConnecting = true, statusMessage = "Waiting for Discord…") }
                    delay(10_000)
                }
            }
        }
    }

    fun setCloseToTray(enabled: Boolean) {
        _state.update { it.copy(closeToTray = enabled) }
        savePreferences()
    }

    fun setAutoSwitchProfiles(enabled: Boolean) {
        val wasConnected = _state.value.isConnected || _state.value.isConnecting
        stopAutoSwitch()
        _state.update { it.copy(autoSwitchProfiles = enabled) }
        savePreferences()
        if (wasConnected) connect()
        else if (!enabled) _state.update { it.copy(statusMessage = "Disconnected") }
    }

    private fun savePreferences() {
        coroutineScope.launch {
            globalSettingsLock.withLock {
                val current = _state.value
                val profileName = lastProfileName
                withContext(Dispatchers.IO) {
                    settingsRepository.saveGlobalSettings(
                        AppGlobalSettings(
                            themeId = current.activeThemeId,
                            customThemeHex = current.customThemeHex,
                            closeToTray = current.closeToTray,
                            autoSwitchProfiles = current.autoSwitchProfiles,
                            connectionMethod = current.rpcMode.name,
                            lastProfileName = profileName
                        )
                    )
                }
            }
        }
    }

    fun switchMode(mode: RpcMode) {
        connectJob?.cancel()
        stopAutoSwitch()
        coroutineScope.launch {
            connectionLock.withLock {
                closeConnection()
                rpcService = createRpcService(mode)
                _state.update { it.copy(rpcMode = mode, statusMessage = "Mode: ${mode.label}") }
                savePreferences()
            }
        }
    }

    fun connect() {
        if (_state.value.autoSwitchProfiles) {
            startAutoSwitch()
            return
        }
        if (connectJob?.isActive == true) return
        connectJob = coroutineScope.launch {
            connectionLock.withLock { publish(_state.value) }
        }
    }

    fun disconnect(onComplete: () -> Unit = {}) {
        connectJob?.cancel()
        stopAutoSwitch()
        coroutineScope.launch {
            try {
                connectionLock.withLock { closeConnection() }
            } finally {
                globalSettingsLock.withLock { onComplete() }
            }
        }
    }

    fun updatePresence() {
        if (_state.value.autoSwitchProfiles) return
        coroutineScope.launch {
            connectionLock.withLock {
                if (_state.value.isConnected) publish(_state.value)
            }
        }
    }

    private suspend fun closeConnection() {
        try {
            withContext(Dispatchers.IO) { rpcService.disconnect() }
        } finally {
            connectedApplicationId = null
            _state.update { it.copy(isConnected = false, isConnecting = false, statusMessage = "Disconnected") }
        }
    }

    private suspend fun publish(activity: AppState): Boolean {
        val applicationId = activity.rpcApplicationId()
        val credential = applicationId ?: activity.token
        val error = activity.configurationError
            ?: "Token is required for Gateway mode".takeIf { credential.isBlank() }
        if (error != null) {
            _state.update { it.copy(statusMessage = error) }
            return false
        }

        try {
            if (!rpcService.isConnected || connectedApplicationId != applicationId) {
                _state.update { it.copy(isConnecting = true, isConnected = false, statusMessage = "Connecting…") }
                val connected = withContext(Dispatchers.IO) { rpcService.connect(credential) }
                connectedApplicationId = applicationId.takeIf { connected }
                _state.update {
                    it.copy(isConnecting = false, isConnected = connected,
                        statusMessage = if (connected) "Connected" else "Connection failed")
                }
                if (!connected) return false
            }
            withContext(Dispatchers.IO) { rpcService.updatePresence(activity) }
            val connected = rpcService.isConnected
            _state.update {
                it.copy(isConnected = connected, isConnecting = false,
                    statusMessage = if (connected) "Presence updated" else "Connection lost")
            }
            return connected
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.update {
                it.copy(isConnecting = false, isConnected = rpcService.isConnected,
                    statusMessage = "Presence failed: ${error.message}")
            }
            return false
        }
    }

    private fun startAutoSwitch() {
        if (autoSwitchJob?.isActive == true) return
        _state.update { it.copy(autoSwitchArmed = true) }
        autoSwitchJob = coroutineScope.launch {
            while (isActive) {
                val (processes, profiles) = withContext(Dispatchers.IO) {
                    processDetector.listProcesses() to settingsRepository.loadAll()
                }
                val retryDelay = connectionLock.withLock {
                    val current = _state.value
                    val matches = processes.filter { it.name in profiles }
                    val process = matches.firstOrNull { it.name == autoActivity?.selectedProcess?.name }
                        ?: matches.firstOrNull { it.name == current.selectedProcess?.name }
                        ?: matches.maxByOrNull { it.pid }
                    val profile = process?.let { profiles[it.name] }
                    if (process == null || profile == null) {
                        if (rpcService.isConnected || current.isConnected || current.isConnecting) closeConnection()
                        autoActivity = null
                        _state.update {
                            it.copy(activeAutoProfile = null, statusMessage = "Waiting for a saved app")
                        }
                        3_000L
                    } else if (autoActivity?.savedSettings != profile || !rpcService.isConnected) {
                        val activity = current.withProfile(process, profile)
                        val published = publish(activity)
                        autoActivity = activity.takeIf { published }
                        if (!published && rpcService.isConnected) {
                            val failure = _state.value.statusMessage
                            closeConnection()
                            _state.update { it.copy(statusMessage = failure) }
                        }
                        _state.update {
                            val editor = if (published && !it.isEditingSettings && !it.isSavingSettings) {
                                it.withProfile(process, profile)
                            } else {
                                it
                            }
                            editor.copy(activeAutoProfile = activity.activityName.takeIf { published })
                        }
                        if (published) 3_000L else 10_000L
                    } else {
                        3_000L
                    }
                }
                delay(retryDelay)
            }
        }
    }

    private fun stopAutoSwitch() {
        autoSwitchJob?.cancel()
        autoSwitchJob = null
        autoActivity = null
        _state.update { it.copy(autoSwitchArmed = false, activeAutoProfile = null) }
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
                _state.update { it.withProfile(process, saved) }
                rememberProfile(process.name)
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

    private fun rememberProfile(name: String?) {
        if (lastProfileName == name) return
        lastProfileName = name
        savePreferences()
    }

    fun clearProcessSelection() {
        if (_state.value.isSavingSettings) return
        rememberProfile(null)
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

    private fun AppState.withProfile(process: ProcessInfo, saved: AppRpcSettings): AppState = copy(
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

    fun toggleEditSettings() {
        val current = _state.value
        if (current.isSavingSettings) return
        if (current.isEditingSettings) {
            // Cancelling edit — revert to saved values
            val saved = current.savedSettings
            if (saved != null) {
                current.selectedProcess?.let { process ->
                    _state.update { it.withProfile(process, saved) }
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
            rememberProfile(process.name)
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
