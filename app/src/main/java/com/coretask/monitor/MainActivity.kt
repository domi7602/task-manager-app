package com.coretask.monitor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsApplications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.coretask.monitor.adb.AdbState
import com.coretask.monitor.ui.components.RunNewTaskDialog
import com.coretask.monitor.ui.components.StatusPill
import com.coretask.monitor.ui.screens.ConnectionScreen
import com.coretask.monitor.ui.screens.DashboardScreen
import com.coretask.monitor.ui.screens.ProcessesScreen
import com.coretask.monitor.ui.screens.ServicesScreen
import com.coretask.monitor.ui.screens.StartupAppsScreen
import com.coretask.monitor.ui.theme.AppThemeMode
import com.coretask.monitor.ui.theme.CoreColors
import com.coretask.monitor.ui.theme.CoreTaskTheme

/**
 * CoreTask — Android Task-Manager im authentischen Windows-11-Fluent-Design (Mica Dark)
 * mit eigenem eingebautem ADB-Client (ohne Root, ohne Shizuku).
 */
class MainActivity : ComponentActivity() {

    private val vm: CoreTaskViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            vm.startNotificationPairing()
            openDeveloperOptions()
        } else {
            vm.postMessage("Ohne Benachrichtigungs-Berechtigung bitte manuelles Pairing unten nutzen.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        setContent {
            val state by vm.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (state.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                )
            }

            CoreTaskTheme(darkTheme = isDark) {
                val snackbarHostState = remember { SnackbarHostState() }
                val config = LocalConfiguration.current
                val isWideScreen = config.screenWidthDp >= 680
                var drawerOpen by remember { mutableStateOf(false) }
                var showRunNewTask by remember { mutableStateOf(false) }

                LaunchedEffect(state.snackbarMessage) {
                    val msg = state.snackbarMessage
                    if (msg != null) {
                        snackbarHostState.showSnackbar(msg)
                        vm.consumeSnackbar()
                    }
                }

                val adbConnected = state.adbState is AdbState.Connected

                Scaffold(
                    containerColor = CoreColors.MicaBg,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = {
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                        ) { data ->
                            Snackbar(
                                snackbarData = data,
                                containerColor = CoreColors.SurfaceElevated,
                                contentColor = CoreColors.TextPrimary
                            )
                        }
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(CoreColors.MicaBg)
                            .padding(innerPadding)
                            .windowInsetsPadding(WindowInsets.statusBars)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        // Windows-11-Titelleiste (Icon + Titel + Globale Suchleiste + ADB-Status)
                        Win11TitleBar(
                            search = state.globalSearch,
                            onSearchChange = vm::setGlobalSearch,
                            adbLive = adbConnected,
                            onClickAdbBadge = { vm.selectTab(Win11Tab.ADB_SETTINGS) }
                        )

                        // Hauptbereich: Linke Win11-Rail + Abgerundetes Content-Panel (#191919)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                // Permanente Win11-Navigation-Rail (52dp im Portrait, 200dp im Landscape)
                                Win11NavigationRail(
                                    selectedTab = state.selectedTab,
                                    expanded = isWideScreen,
                                    onToggleDrawer = {
                                        if (!isWideScreen) drawerOpen = !drawerOpen
                                    },
                                    onSelectTab = { tab ->
                                        vm.selectTab(tab)
                                        drawerOpen = false
                                    }
                                )

                                // Abgerundetes Win11-Content-Panel (#191919 mit 1dp Hairline)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(topStart = 10.dp))
                                        .background(CoreColors.Bg)
                                        .border(
                                            width = 1.dp,
                                            color = CoreColors.Border,
                                            shape = RoundedCornerShape(topStart = 10.dp)
                                        )
                                ) {
                                    when (state.selectedTab) {
                                        Win11Tab.PROCESSES -> ProcessesScreen(
                                            state = state,
                                            onSortChange = vm::setProcessSort,
                                            onRefresh = vm::manualRefreshProcesses,
                                            onOpenRunNewTask = { showRunNewTask = true },
                                            loadIcon = vm::loadAppIcon,
                                            onInspectDetail = vm::inspectProcessDetail,
                                            onForceStop = vm::forceStopApp,
                                            onRestrictBg = vm::setAppBackgroundRestricted,
                                            onSetDisabled = vm::setAppDisabled
                                        )
                                        Win11Tab.PERFORMANCE -> DashboardScreen(
                                            state = state,
                                            isWide = isWideScreen,
                                            onRefresh = vm::manualRefreshDashboard,
                                            onOpenRunNewTask = { showRunNewTask = true },
                                            onOpenConnectionTab = { vm.selectTab(Win11Tab.ADB_SETTINGS) }
                                        )
                                        Win11Tab.STARTUP_APPS -> StartupAppsScreen(
                                            state = state,
                                            onRefresh = vm::manualRefreshStartupApps,
                                            onToggleSystem = vm::toggleSystemInStartup,
                                            onToggleOnlyDisabled = vm::toggleOnlyDisabledInStartup,
                                            onOpenRunNewTask = { showRunNewTask = true },
                                            loadIcon = vm::loadAppIcon,
                                            onSetDisabled = vm::setAppDisabled,
                                            onRestrictBg = vm::setAppBackgroundRestricted
                                        )
                                        Win11Tab.SERVICES -> ServicesScreen(
                                            state = state,
                                            onSubTabChange = vm::setServicesSubTab,
                                            onRefresh = vm::manualRefreshServices,
                                            onOpenRunNewTask = { showRunNewTask = true },
                                            loadIcon = vm::loadAppIcon,
                                            onStopService = vm::stopServiceComponent,
                                            onSetComponentDisabled = vm::setServiceComponentDisabled,
                                            onForceStopApp = vm::forceStopApp,
                                            onRestrictBg = vm::setAppBackgroundRestricted,
                                            onSetAppDisabled = vm::setAppDisabled
                                        )
                                        Win11Tab.ADB_SETTINGS -> ConnectionScreen(
                                            state = state,
                                            onSelectThemeMode = vm::setThemeMode,
                                            onAutoConnect = vm::autoConnect,
                                            onDisconnect = vm::disconnectAdb,
                                            onStartNotificationPairing = ::requestNotificationPairing,
                                            onManualPair = vm::pairWirelessManual,
                                            onConnectTls = vm::connectTls,
                                            onConnectTcp = vm::connectTcp,
                                            onRunShell = { vm.runShellCommand(it) },
                                            onClearShell = vm::clearShellOutput,
                                            onPostMessage = vm::postMessage
                                        )
                                    }
                                }
                            }

                            // Ausklappbare Win11-Sidebar als Overlay im Hochformat (wie Win11 ≡)
                            if (!isWideScreen) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = drawerOpen,
                                    enter = fadeIn(),
                                    exit = fadeOut()
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(Color.Black.copy(alpha = 0.45f))
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null
                                            ) { drawerOpen = false }
                                    )
                                }
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = drawerOpen,
                                    enter = slideInHorizontally(initialOffsetX = { -it }),
                                    exit = slideOutHorizontally(targetOffsetX = { -it })
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .width(228.dp)
                                            .background(CoreColors.MicaBg)
                                            .border(1.dp, CoreColors.Border)
                                    ) {
                                        Win11NavigationRail(
                                            selectedTab = state.selectedTab,
                                            expanded = true,
                                            onToggleDrawer = { drawerOpen = false },
                                            onSelectTab = { tab ->
                                                vm.selectTab(tab)
                                                drawerOpen = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (showRunNewTask) {
                        RunNewTaskDialog(
                            adbConnected = adbConnected,
                            onRunShell = { cmd -> vm.runShellCommand(cmd, switchToAdbTab = true) },
                            onLaunchPackage = vm::launchPackageOrShell,
                            onDismiss = { showRunNewTask = false }
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onForegroundStart()
    }

    override fun onStop() {
        super.onStop()
        vm.onForegroundStop()
    }

    private fun requestNotificationPairing() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        vm.startNotificationPairing()
        openDeveloperOptions()
    }

    private fun openDeveloperOptions() {
        runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            .onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }
}

@Composable
private fun Win11TitleBar(
    search: String,
    onSearchChange: (String) -> Unit,
    adbLive: Boolean,
    onClickAdbBadge: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(CoreColors.MicaBg)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Kleines blaues Win11-Task-Manager-Icon
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(CoreColors.Accent.copy(alpha = 0.18f))
                .border(1.dp, CoreColors.Accent.copy(alpha = 0.7f), RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ShowChart,
                contentDescription = "Task-Manager",
                tint = CoreColors.Accent,
                modifier = Modifier.size(16.dp)
            )
        }

        // Win11-Suchleiste mittig
        Row(
            modifier = Modifier
                .weight(1f)
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(CoreColors.SearchBg)
                .border(1.dp, CoreColors.SearchBorder, RoundedCornerShape(6.dp))
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = CoreColors.TextMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(7.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (search.isEmpty()) {
                    Text(
                        text = "Name, Paket oder PID suchen",
                        color = CoreColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = search,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = CoreColors.TextPrimary,
                        fontSize = 12.5.sp
                    ),
                    cursorBrush = SolidColor(CoreColors.Accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (search.isNotEmpty()) {
                IconButton(
                    onClick = { onSearchChange("") },
                    modifier = Modifier.size(22.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Clear,
                        contentDescription = "Suche leeren",
                        tint = CoreColors.TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        StatusPill(
            text = if (adbLive) "ADB LIVE" else "Basis",
            accentColor = if (adbLive) CoreColors.Accent else CoreColors.Warn,
            onClick = onClickAdbBadge
        )
    }
}

@Composable
private fun Win11NavigationRail(
    selectedTab: Win11Tab,
    expanded: Boolean,
    onToggleDrawer: () -> Unit,
    onSelectTab: (Win11Tab) -> Unit
) {
    val railWidth = if (expanded) 216.dp else 52.dp
    val mainItems = remember {
        listOf(
            Win11Tab.PROCESSES to Icons.Rounded.Apps,
            Win11Tab.PERFORMANCE to Icons.Rounded.MonitorHeart,
            Win11Tab.STARTUP_APPS to Icons.Rounded.RocketLaunch,
            Win11Tab.SERVICES to Icons.Rounded.SettingsApplications
        )
    }

    Column(
        modifier = Modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(CoreColors.MicaBg)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = if (expanded) Alignment.Start else Alignment.CenterHorizontally
    ) {
        // Hamburger-Button ≡ oben links wie im echten Windows 11 Task Manager
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(onClick = onToggleDrawer)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = "Menü",
                tint = CoreColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            if (expanded) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "Task-Manager",
                    color = CoreColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        mainItems.forEach { (tab, icon) ->
            Win11RailItem(
                label = tab.label,
                icon = icon,
                selected = selectedTab == tab,
                expanded = expanded,
                onClick = { onSelectTab(tab) }
            )
            Spacer(Modifier.height(3.dp))
        }

        Spacer(Modifier.weight(1f))

        // Unten fest verankert wie „Settings“ in Windows 11
        Win11RailItem(
            label = Win11Tab.ADB_SETTINGS.label,
            icon = Icons.Rounded.Settings,
            selected = selectedTab == Win11Tab.ADB_SETTINGS,
            expanded = expanded,
            onClick = { onSelectTab(Win11Tab.ADB_SETTINGS) }
        )
    }
}

@Composable
private fun Win11RailItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val bg = if (selected) CoreColors.SurfaceElevated else Color.Transparent
    val iconTint = if (selected) CoreColors.Accent else CoreColors.TextSecondary
    val textTint = if (selected) CoreColors.TextPrimary else CoreColors.TextSecondary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
    ) {
        // Ikonischer vertikaler leuchtend blauer Win11-Aktiv-Strich links!
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 1.dp)
                    .width(3.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(CoreColors.Accent)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (expanded) 12.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
            if (expanded) {
                Spacer(Modifier.width(12.dp))
                Text(
                    text = label,
                    color = textTint,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
