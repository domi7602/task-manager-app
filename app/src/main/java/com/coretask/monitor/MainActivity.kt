package com.coretask.monitor

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.coretask.monitor.adb.AdbManager
import com.coretask.monitor.data.LocalTelemetry
import com.coretask.monitor.data.ShellTelemetry
import com.coretask.monitor.ui.ConnectionTab
import com.coretask.monitor.ui.CoreTheme
import com.coretask.monitor.ui.DashboardTab
import com.coretask.monitor.ui.ProcessesTab
import com.coretask.monitor.ui.ServicesTab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * CoreTask — eigenständiger Android-Task-Manager von 0 gebaut (ohne Root, ohne Shizuku, ohne UI-Frameworks).
 */
class MainActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var adbManager: AdbManager
    private lateinit var localTelemetry: LocalTelemetry
    private lateinit var shellTelemetry: ShellTelemetry

    private lateinit var dashboardTab: DashboardTab
    private lateinit var processesTab: ProcessesTab
    private lateinit var servicesTab: ServicesTab
    private lateinit var connectionTab: ConnectionTab

    private lateinit var tabContainer: FrameLayout
    private val navItems = mutableListOf<TextView>()
    private var currentTab = 0
    private var pollingJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Edge-to-Edge mit dunklen Systemleisten-Icons (helle Symbole auf AMOLED-Schwarz)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        adbManager = AdbManager(applicationContext)
        localTelemetry = LocalTelemetry(applicationContext)
        shellTelemetry = ShellTelemetry(adbManager, localTelemetry)

        buildLayout()
        observeAdbState()
        selectTab(0)

        // Beim Start automatisch versuchen, lokalen ADB-Port zu verbinden
        scope.launch {
            adbManager.startMdns()
            adbManager.tryAutoConnect()
            refreshCurrentTabOnce()
        }
    }

    private fun buildLayout() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CoreTheme.BG)
        }

        // Top-Inset-Spacer für Statusleiste / Notch
        val topSpacer = View(this).apply {
            setBackgroundColor(CoreTheme.BG)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }
        root.addView(topSpacer)

        tabContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        dashboardTab = DashboardTab(this) { selectTab(3) }
        processesTab = ProcessesTab(
            ctx = this,
            scope = scope,
            local = localTelemetry,
            isAdbConnected = { adbManager.isConnected },
            onRefreshRequest = { scope.launch { refreshProcesses() } },
            onInspectDetail = { pid, name -> shellTelemetry.readProcessDetail(pid, name) },
            onForceStop = { pkg -> shellTelemetry.forceStop(pkg) },
            onRestrictBg = { pkg, restrict -> shellTelemetry.restrictBackground(pkg, restrict) },
            onSetDisabled = { pkg, disable -> shellTelemetry.setDisabled(pkg, disable) }
        )
        servicesTab = ServicesTab(this) {
            scope.launch { refreshServices() }
        }
        connectionTab = ConnectionTab(
            ctx = this,
            scope = scope,
            adb = adbManager,
            onRunShell = { cmd -> shellTelemetry.runCustomShell(cmd) },
            onConnected = {
                scope.launch {
                    refreshCurrentTabOnce()
                    selectTab(0)
                }
            }
        )

        tabContainer.addView(dashboardTab.rootView)
        tabContainer.addView(processesTab.rootView)
        tabContainer.addView(servicesTab.rootView)
        tabContainer.addView(connectionTab.rootView)
        root.addView(tabContainer)

        // Untere Navigationsleiste (4 Tabs)
        val divider = View(this).apply {
            setBackgroundColor(CoreTheme.BORDER)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(this@MainActivity, 1))
        }
        root.addView(divider)

        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CoreTheme.SURFACE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        listOf("Dashboard", "Prozesse", "Dienste", "ADB").forEachIndexed { idx, label ->
            val tv = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                val padV = CoreTheme.dp(this@MainActivity, 14)
                setPadding(0, padV, 0, padV)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { selectTab(idx) }
            }
            navItems.add(tv)
            bottomBar.addView(tv)
        }
        root.addView(bottomBar)

        // System-Bar-Insets sauber anwenden (Statusbar oben, Navigationsleiste unten)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topSpacer.layoutParams = (topSpacer.layoutParams as LinearLayout.LayoutParams).apply {
                height = bars.top
            }
            bottomBar.setPadding(0, 0, 0, bars.bottom)
            insets
        }

        setContentView(root)
    }

    private fun observeAdbState() {
        scope.launch {
            adbManager.state.collectLatest { state ->
                connectionTab.updateState(state)
            }
        }
        scope.launch {
            adbManager.discoveredConnectPort.collectLatest { port ->
                connectionTab.updateMdns(port, adbManager.discoveredPairingPort.value)
            }
        }
        scope.launch {
            adbManager.discoveredPairingPort.collectLatest { port ->
                connectionTab.updateMdns(adbManager.discoveredConnectPort.value, port)
            }
        }
    }

    private fun selectTab(index: Int) {
        currentTab = index
        val views = listOf(dashboardTab.rootView, processesTab.rootView, servicesTab.rootView, connectionTab.rootView)
        views.forEachIndexed { i, v -> v.visibility = if (i == index) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { i, tv ->
            val active = i == index
            tv.setTextColor(if (active) CoreTheme.ACCENT else CoreTheme.TEXT_MUTED)
            tv.setBackgroundColor(if (active) Color.argb(26, 0, 229, 160) else Color.TRANSPARENT)
        }
        scope.launch { refreshCurrentTabOnce() }
    }

    override fun onResume() {
        super.onResume()
        adbManager.startMdns()
        startLivePolling()
    }

    override fun onPause() {
        super.onPause()
        pollingJob?.cancel()
        pollingJob = null
        adbManager.stopMdns()
    }

    override fun onDestroy() {
        super.onDestroy()
        adbManager.stopMdns()
        adbManager.disconnect()
        scope.cancel()
    }

    private fun startLivePolling() {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                when (currentTab) {
                    0 -> {
                        refreshDashboard()
                        delay(1500)
                    }
                    1 -> {
                        refreshProcesses()
                        delay(4500)
                    }
                    2 -> {
                        refreshServices()
                        delay(6000)
                    }
                    else -> {
                        delay(2500)
                    }
                }
            }
        }
    }

    private suspend fun refreshCurrentTabOnce() {
        when (currentTab) {
            0 -> refreshDashboard()
            1 -> refreshProcesses()
            2 -> refreshServices()
        }
    }

    private suspend fun refreshDashboard() {
        val snap = withContext(Dispatchers.IO) {
            shellTelemetry.readDashboardSnapshot() ?: localTelemetry.readDashboardSnapshot()
        }
        dashboardTab.update(snap)
    }

    private suspend fun refreshProcesses() {
        val (list, adbOk) = withContext(Dispatchers.IO) {
            val fromAdb = shellTelemetry.readProcesses()
            if (fromAdb != null) fromAdb to true
            else localTelemetry.readInstalledAppsFallback() to false
        }
        processesTab.update(list, adbOk)
    }

    private suspend fun refreshServices() {
        val pair = withContext(Dispatchers.IO) {
            shellTelemetry.readServicesAndWakeLocks()
        }
        if (pair != null) {
            servicesTab.update(pair.first, pair.second, adbConnected = true)
        } else {
            servicesTab.update(emptyList(), emptyList(), adbConnected = false)
        }
    }
}
