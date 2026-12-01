package com.coretask.monitor

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.coretask.monitor.adb.AdbPairingNotification
import com.coretask.monitor.adb.AdbState
import com.coretask.monitor.data.DashboardSnapshot
import com.coretask.monitor.data.DisabledComponentEntry
import com.coretask.monitor.data.ProcessDetail
import com.coretask.monitor.data.ProcessInfo
import com.coretask.monitor.data.ServiceInfo
import com.coretask.monitor.data.WakeLockInfo
import com.coretask.monitor.ui.theme.AppThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Win11Tab(val label: String) {
    PROCESSES("Prozesse"),
    PERFORMANCE("Leistung"),
    STARTUP_APPS("Autostart-Apps"),
    SERVICES("Dienste"),
    ADB_SETTINGS("ADB & Einstellungen")
}

enum class ProcessSort(val label: String) {
    RAM("Arbeitsspeicher"),
    CPU("CPU"),
    NAME("Name")
}

enum class ServicesSubTab(val label: String) {
    SERVICES("Dienste"),
    WAKELOCKS("WakeLocks"),
    DISABLED("Deaktiviert")
}

data class CoreTaskUiState(
    val selectedTab: Win11Tab = Win11Tab.PROCESSES,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val globalSearch: String = "",
    val adbState: AdbState = AdbState.Disconnected,
    val mdnsConnectPort: Int? = null,
    val mdnsPairingPort: Int? = null,
    val lastTlsPort: Int = 0,
    val lastTcpPort: Int = 5555,

    // Leistung (60s-Verlaufsgraphen)
    val dashboard: DashboardSnapshot = DashboardSnapshot(),
    val cpuHistory: List<Float> = emptyList(),
    val ramHistory: List<Float> = emptyList(),
    val gpuHistory: List<Float> = emptyList(),
    val netHistoryKbps: List<Float> = emptyList(),
    val batteryWattHistory: List<Float> = emptyList(),
    val isDashboardRefreshing: Boolean = false,

    // Prozesse
    val processes: List<ProcessInfo> = emptyList(),
    val processesAdbActive: Boolean = false,
    val hasLoadedProcessesOnce: Boolean = false,
    val isProcessesRefreshing: Boolean = false,
    val processSort: ProcessSort = ProcessSort.RAM,

    // Autostart-Apps (Benutzer- & eingefrorene Apps)
    val managedApps: List<ProcessInfo> = emptyList(),
    val isStartupRefreshing: Boolean = false,
    val showSystemInStartup: Boolean = false,
    val onlyDisabledInStartup: Boolean = false,

    // Dienste & WakeLocks
    val services: List<ServiceInfo> = emptyList(),
    val wakeLocks: List<WakeLockInfo> = emptyList(),
    val disabledComponents: List<DisabledComponentEntry> = emptyList(),
    val servicesAdbActive: Boolean = false,
    val isServicesRefreshing: Boolean = false,
    val servicesSubTab: ServicesSubTab = ServicesSubTab.SERVICES,

    // Shell-Konsole
    val shellOutput: String = "Bereit. Tippe einen Quick-Command an oder gib einen Befehl ein.",
    val shellHistory: List<String> = emptyList(),
    val shellRunning: Boolean = false,
    val snackbarMessage: String? = null
)

class CoreTaskViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CoreTaskApp
    val adb = app.adbManager
    val local = app.localTelemetry
    val shell = app.shellTelemetry
    private val disabledStore = app.disabledComponentsStore
    private val uiPrefs = app.getSharedPreferences("coretask_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(
        CoreTaskUiState(
            themeMode = runCatching {
                AppThemeMode.valueOf(uiPrefs.getString("app_theme_mode", AppThemeMode.DARK.name) ?: AppThemeMode.DARK.name)
            }.getOrDefault(AppThemeMode.DARK),
            lastTlsPort = adb.lastTlsPort,
            lastTcpPort = adb.lastTcpPort,
            disabledComponents = disabledStore.entries.value
        )
    )
    val uiState: StateFlow<CoreTaskUiState> = _uiState.asStateFlow()

    private val cpuSamples = ArrayDeque<Float>(60)
    private val ramSamples = ArrayDeque<Float>(60)
    private val gpuSamples = ArrayDeque<Float>(60)
    private val netSamplesKbps = ArrayDeque<Float>(60)
    private val wattSamples = ArrayDeque<Float>(60)

    private var pollingJob: Job? = null
    private var foregroundActive = false
    private var autoConnectTriedForPort: Int? = null

    init {
        observeFlows()
        viewModelScope.launch {
            adb.startMdns()
            adb.tryAutoConnect()
            refreshDashboard(userInitiated = false)
            refreshCurrentTabOnce()
        }
    }

    private fun observeFlows() {
        viewModelScope.launch {
            adb.state.collectLatest { st ->
                val disconnected = st is AdbState.Disconnected || st is AdbState.Error
                if (disconnected) {
                    autoConnectTriedForPort = null
                }
                _uiState.update {
                    it.copy(
                        adbState = st,
                        lastTlsPort = adb.lastTlsPort,
                        lastTcpPort = adb.lastTcpPort,
                        dashboard = if (disconnected) it.dashboard.copy(adbMode = false) else it.dashboard,
                        processesAdbActive = if (disconnected) false else it.processesAdbActive,
                        servicesAdbActive = if (disconnected) false else it.servicesAdbActive
                    )
                }
                if (st is AdbState.Connected) {
                    refreshDashboard(userInitiated = false)
                    refreshCurrentTabOnce()
                }
            }
        }
        viewModelScope.launch {
            adb.discoveredConnectPort.collectLatest { port ->
                _uiState.update { it.copy(mdnsConnectPort = port, lastTlsPort = adb.lastTlsPort) }
                if (port != null && !adb.isConnected && autoConnectTriedForPort != port) {
                    autoConnectTriedForPort = port
                    if (adb.tryAutoConnect()) {
                        refreshDashboard(userInitiated = false)
                        refreshCurrentTabOnce()
                    }
                }
            }
        }
        viewModelScope.launch {
            adb.discoveredPairingPort.collectLatest { port ->
                _uiState.update { it.copy(mdnsPairingPort = port) }
            }
        }
        viewModelScope.launch {
            disabledStore.entries.collectLatest { entries ->
                _uiState.update { it.copy(disabledComponents = entries) }
            }
        }
    }

    fun onForegroundStart() {
        foregroundActive = true
        adb.isAppForeground = true
        adb.startMdns()
        startLivePolling()
    }

    fun onForegroundStop() {
        foregroundActive = false
        adb.isAppForeground = false
        pollingJob?.cancel()
        pollingJob = null
        if (!AdbPairingNotification.isPairingActive) {
            adb.stopMdns()
        }
    }

    fun selectTab(tab: Win11Tab) {
        _uiState.update { it.copy(selectedTab = tab) }
        viewModelScope.launch { refreshCurrentTabOnce() }
    }

    fun setThemeMode(mode: AppThemeMode) {
        uiPrefs.edit().putString("app_theme_mode", mode.name).apply()
        _uiState.update { it.copy(themeMode = mode) }
    }

    fun setGlobalSearch(query: String) {
        _uiState.update { it.copy(globalSearch = query) }
    }

    fun setProcessSort(sort: ProcessSort) {
        _uiState.update { it.copy(processSort = sort) }
    }

    fun toggleSystemInStartup() {
        _uiState.update { it.copy(showSystemInStartup = !it.showSystemInStartup) }
        viewModelScope.launch { refreshStartupApps(userInitiated = false) }
    }

    fun toggleOnlyDisabledInStartup() {
        _uiState.update { it.copy(onlyDisabledInStartup = !it.onlyDisabledInStartup) }
    }

    fun setServicesSubTab(subTab: ServicesSubTab) {
        _uiState.update { it.copy(servicesSubTab = subTab) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun postMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    suspend fun loadAppIcon(packageName: String): Drawable? = withContext(Dispatchers.IO) {
        local.getAppIcon(packageName)
    }

    // --- Live Polling ---

    private fun startLivePolling() {
        pollingJob?.cancel()
        pollingJob = viewModelScope.launch {
            while (isActive && foregroundActive) {
                when (_uiState.value.selectedTab) {
                    Win11Tab.PROCESSES -> {
                        refreshDashboard(userInitiated = false)
                        refreshProcesses(userInitiated = false)
                        delay(4000)
                    }
                    Win11Tab.PERFORMANCE -> {
                        refreshDashboard(userInitiated = false)
                        delay(1500)
                    }
                    Win11Tab.STARTUP_APPS -> {
                        refreshStartupApps(userInitiated = false)
                        delay(8000)
                    }
                    Win11Tab.SERVICES -> {
                        refreshServices(userInitiated = false)
                        delay(6000)
                    }
                    Win11Tab.ADB_SETTINGS -> {
                        delay(2500)
                    }
                }
            }
        }
    }

    private suspend fun refreshCurrentTabOnce() {
        when (_uiState.value.selectedTab) {
            Win11Tab.PROCESSES -> {
                refreshDashboard(userInitiated = false)
                refreshProcesses(userInitiated = false)
            }
            Win11Tab.PERFORMANCE -> refreshDashboard(userInitiated = false)
            Win11Tab.STARTUP_APPS -> refreshStartupApps(userInitiated = false)
            Win11Tab.SERVICES -> refreshServices(userInitiated = false)
            Win11Tab.ADB_SETTINGS -> Unit
        }
    }

    fun manualRefreshDashboard() {
        viewModelScope.launch { refreshDashboard(userInitiated = true) }
    }

    fun manualRefreshProcesses() {
        viewModelScope.launch {
            refreshDashboard(userInitiated = false)
            refreshProcesses(userInitiated = true)
        }
    }

    fun manualRefreshStartupApps() {
        viewModelScope.launch { refreshStartupApps(userInitiated = true) }
    }

    fun manualRefreshServices() {
        viewModelScope.launch { refreshServices(userInitiated = true) }
    }

    private fun pushSample(queue: ArrayDeque<Float>, value: Float) {
        if (queue.size >= 60) queue.removeFirst()
        queue.addLast(value)
    }

    private suspend fun refreshDashboard(userInitiated: Boolean) {
        if (userInitiated) _uiState.update { it.copy(isDashboardRefreshing = true) }
        val snap = withContext(Dispatchers.IO) {
            runCatching { shell.readDashboardSnapshot() }.getOrNull()
                ?: local.readDashboardSnapshot()
        }
        if (snap.adbMode) {
            pushSample(cpuSamples, snap.cpu.totalUsagePercent.coerceIn(0f, 100f))
        }
        pushSample(ramSamples, snap.ram.usedPercent.coerceIn(0f, 100f))
        if (snap.gpu.available) {
            val gpuVal = snap.gpu.usagePercent ?: (snap.gpu.memoryBytes / (1024f * 1024f))
            pushSample(gpuSamples, gpuVal.coerceAtLeast(0f))
        }
        val totalKbps = ((snap.network.rxBytesPerSec + snap.network.txBytesPerSec) / 1024f).coerceAtLeast(0f)
        pushSample(netSamplesKbps, totalKbps)
        pushSample(wattSamples, snap.battery.powerWatts.coerceAtLeast(0f))

        _uiState.update {
            it.copy(
                dashboard = snap,
                cpuHistory = cpuSamples.toList(),
                ramHistory = ramSamples.toList(),
                gpuHistory = gpuSamples.toList(),
                netHistoryKbps = netSamplesKbps.toList(),
                batteryWattHistory = wattSamples.toList(),
                isDashboardRefreshing = false
            )
        }
    }

    private suspend fun refreshProcesses(userInitiated: Boolean) {
        if (userInitiated) _uiState.update { it.copy(isProcessesRefreshing = true) }
        val (list, adbOk) = withContext(Dispatchers.IO) {
            val fromAdb = runCatching { shell.readProcesses() }.getOrNull()
            if (fromAdb != null) fromAdb to true
            else local.readInstalledAppsFallback() to false
        }
        _uiState.update {
            it.copy(
                processes = list,
                processesAdbActive = adbOk,
                hasLoadedProcessesOnce = true,
                isProcessesRefreshing = false
            )
        }
    }

    private suspend fun refreshStartupApps(userInitiated: Boolean) {
        if (userInitiated) _uiState.update { it.copy(isStartupRefreshing = true) }
        val includeSys = _uiState.value.showSystemInStartup
        val apps = withContext(Dispatchers.IO) {
            val disabledFromAdb = runCatching { shell.readDisabledPackagesSet() }.getOrNull().orEmpty()
            local.readManagedApps(extraDisabledPackages = disabledFromAdb, includeSystem = includeSys)
        }
        _uiState.update {
            it.copy(
                managedApps = apps,
                isStartupRefreshing = false
            )
        }
    }

    private suspend fun refreshServices(userInitiated: Boolean) {
        if (userInitiated) _uiState.update { it.copy(isServicesRefreshing = true) }
        val pair = withContext(Dispatchers.IO) {
            runCatching { shell.readServicesAndWakeLocks() }.getOrNull()
        }
        _uiState.update {
            if (pair != null) {
                it.copy(
                    services = pair.first,
                    wakeLocks = pair.second,
                    servicesAdbActive = true,
                    isServicesRefreshing = false
                )
            } else {
                it.copy(
                    services = emptyList(),
                    wakeLocks = emptyList(),
                    servicesAdbActive = false,
                    isServicesRefreshing = false
                )
            }
        }
    }

    // --- Prozess-, App- & Service-Aktionen ---

    suspend fun inspectProcessDetail(pid: Int, processName: String): ProcessDetail? =
        withContext(Dispatchers.IO) { runCatching { shell.readProcessDetail(pid, processName) }.getOrNull() }

    fun forceStopApp(packageName: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { shell.forceStop(packageName) }
            postMessage(res.getOrElse { it.message ?: "Fehler beim Beenden" })
            refreshProcesses(false)
            if (_uiState.value.selectedTab == Win11Tab.SERVICES) refreshServices(false)
        }
    }

    fun setAppBackgroundRestricted(packageName: String, restrict: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { shell.restrictBackground(packageName, restrict) }
            postMessage(res.getOrElse { it.message ?: "Fehler beim Effizienzmodus" })
        }
    }

    fun setAppDisabled(packageName: String, disable: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { shell.setDisabled(packageName, disable) }
            postMessage(res.getOrElse { it.message ?: "Fehler beim Ändern des App-Status" })
            refreshProcesses(false)
            refreshStartupApps(false)
            if (_uiState.value.selectedTab == Win11Tab.SERVICES) refreshServices(false)
        }
    }

    fun stopServiceComponent(packageName: String, componentShort: String) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { shell.stopService(packageName, componentShort) }
            postMessage(res.getOrElse { it.message ?: "Fehler beim Stoppen des Dienstes" })
            refreshServices(false)
        }
    }

    fun setServiceComponentDisabled(packageName: String, componentShort: String, appLabel: String, disable: Boolean) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { shell.setComponentDisabled(packageName, componentShort, disable) }
            res.onSuccess { msg ->
                if (disable) {
                    disabledStore.recordDisabled(packageName, componentShort, appLabel)
                } else {
                    disabledStore.removeEnabled(packageName, componentShort)
                }
                postMessage(msg)
                refreshServices(false)
            }.onFailure { err ->
                postMessage(err.message ?: "Komponente konnte nicht geändert werden")
            }
        }
    }

    fun launchPackageOrShell(packageName: String) {
        viewModelScope.launch {
            val launchedLocal = runCatching {
                val intent = app.packageManager.getLaunchIntentForPackage(packageName)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    app.startActivity(intent)
                    true
                } else false
            }.getOrDefault(false)

            if (launchedLocal) {
                postMessage("Gestartet: $packageName")
            } else if (adb.isConnected) {
                val res = withContext(Dispatchers.IO) { shell.launchApp(packageName) }
                postMessage(res.getOrElse { it.message ?: "Konnte nicht gestartet werden" })
            } else {
                postMessage("Paket „$packageName“ nicht gefunden.")
            }
        }
    }

    // --- ADB-Verbindung & Shell ---

    fun autoConnect() {
        viewModelScope.launch {
            val ok = adb.tryAutoConnect()
            if (ok) {
                postMessage("ADB erfolgreich verbunden!")
                selectTab(Win11Tab.PROCESSES)
            } else {
                postMessage("Kein aktiver lokaler ADB-Port gefunden.")
            }
        }
    }

    fun connectTls(port: Int) {
        if (port !in 1..65535) {
            postMessage("Bitte gültigen Connect-Port (1–65535) eingeben.")
            return
        }
        viewModelScope.launch {
            if (adb.connectTls("127.0.0.1", port)) {
                postMessage("Wireless ADB (TLS :$port) verbunden!")
                selectTab(Win11Tab.PROCESSES)
            }
        }
    }

    fun connectTcp(port: Int) {
        if (port !in 1..65535) {
            postMessage("Bitte gültigen TCP-Port (1–65535) eingeben.")
            return
        }
        viewModelScope.launch {
            if (adb.connectTcp("127.0.0.1", port)) {
                postMessage("ADB TCP (:$port) verbunden!")
                selectTab(Win11Tab.PROCESSES)
            }
        }
    }

    fun pairWirelessManual(port: Int, code: String) {
        viewModelScope.launch {
            val res = adb.pairWireless("127.0.0.1", port, code)
            res.onSuccess { guid ->
                postMessage("Gekoppelt ($guid)! Verbinde…")
                val connectPort = adb.discoveredConnectPort.value ?: adb.lastTlsPort.takeIf { it > 0 }
                if (connectPort != null && adb.connectTls("127.0.0.1", connectPort)) {
                    selectTab(Win11Tab.PROCESSES)
                }
            }.onFailure { err ->
                postMessage(err.message ?: "Kopplung fehlgeschlagen")
            }
        }
    }

    fun startNotificationPairing() {
        adb.startMdns()
        AdbPairingNotification.showPairingPrompt(app.applicationContext, adb.discoveredPairingPort.value)
        postMessage("Pairing-Benachrichtigung aktiv — öffne jetzt die Entwickleroptionen!")
    }

    fun disconnectAdb() {
        adb.disconnect()
        autoConnectTriedForPort = null
        postMessage("ADB-Verbindung getrennt.")
    }

    fun runShellCommand(command: String, switchToAdbTab: Boolean = false) {
        val clean = command.trim()
        if (clean.isEmpty()) return
        _uiState.update { state ->
            val updatedHistory = (listOf(clean) + state.shellHistory.filterNot { it == clean }).take(10)
            state.copy(
                selectedTab = if (switchToAdbTab) Win11Tab.ADB_SETTINGS else state.selectedTab,
                shellRunning = true,
                shellOutput = "Führe aus: $clean …",
                shellHistory = updatedHistory
            )
        }
        viewModelScope.launch {
            val out = withContext(Dispatchers.IO) { shell.runCustomShell(clean) }
            _uiState.update {
                it.copy(
                    shellRunning = false,
                    shellOutput = out.trim().ifEmpty { "(leere Ausgabe)" }
                )
            }
        }
    }

    fun clearShellOutput() {
        _uiState.update { it.copy(shellOutput = "Bereit.") }
    }
}
