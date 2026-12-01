package com.coretask.monitor.ui.screens

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coretask.monitor.CoreTaskUiState
import com.coretask.monitor.ServicesSubTab
import com.coretask.monitor.data.DisabledComponentEntry
import com.coretask.monitor.data.ProtectionLevel
import com.coretask.monitor.data.ServiceInfo
import com.coretask.monitor.data.WakeLockInfo
import com.coretask.monitor.ui.components.AsyncAppIcon
import com.coretask.monitor.ui.components.SheetActionButton
import com.coretask.monitor.ui.components.StatusPill
import com.coretask.monitor.ui.components.SystemWarnConfirmDialog
import com.coretask.monitor.ui.components.Win11ToolbarButton
import com.coretask.monitor.ui.theme.CoreColors

/**
 * Authentische Windows 11 Task-Manager „Dienste“-Ansicht (Screenshot 3):
 * Kompakte Tabelle (Name | PID | Status) mit Top-Toolbar (Beenden, Deaktivieren, Aktivieren, Details)
 * plus Umschalter für WakeLocks und deaktivierte Komponenten.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ServicesScreen(
    state: CoreTaskUiState,
    onSubTabChange: (ServicesSubTab) -> Unit,
    onRefresh: () -> Unit,
    onOpenRunNewTask: () -> Unit,
    loadIcon: suspend (String) -> Drawable?,
    onStopService: (packageName: String, componentShort: String) -> Unit,
    onSetComponentDisabled: (packageName: String, componentShort: String, appLabel: String, disable: Boolean) -> Unit,
    onForceStopApp: (String) -> Unit,
    onRestrictBg: (String, Boolean) -> Unit,
    onSetAppDisabled: (String, Boolean) -> Unit
) {
    val ctx = LocalContext.current
    var selectedSrvKey by remember { mutableStateOf<String?>(null) }
    var selectedDisabledKey by remember { mutableStateOf<String?>(null) }
    var detailService by remember { mutableStateOf<ServiceInfo?>(null) }
    var detailWakeLock by remember { mutableStateOf<WakeLockInfo?>(null) }
    var pendingConfirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var pendingConfirmTarget by remember { mutableStateOf("") }

    val query = state.globalSearch.trim().lowercase()

    val filteredServices = remember(state.services, query) {
        if (query.isEmpty()) state.services
        else state.services.filter {
            it.appLabel.lowercase().contains(query) ||
                it.packageName.lowercase().contains(query) ||
                it.componentShort.lowercase().contains(query) ||
                it.pid.toString() == query
        }
    }

    val filteredWakeLocks = remember(state.wakeLocks, query) {
        if (query.isEmpty()) state.wakeLocks
        else state.wakeLocks.filter {
            it.name.lowercase().contains(query) ||
                it.detail.lowercase().contains(query) ||
                it.appLabel.orEmpty().lowercase().contains(query) ||
                it.packageName.orEmpty().lowercase().contains(query)
        }
    }

    val filteredDisabled = remember(state.disabledComponents, query) {
        if (query.isEmpty()) state.disabledComponents
        else state.disabledComponents.filter {
            it.appLabel.lowercase().contains(query) ||
                it.packageName.lowercase().contains(query) ||
                it.componentShort.lowercase().contains(query)
        }
    }

    val selectedService = remember(selectedSrvKey, filteredServices) {
        filteredServices.firstOrNull { "${it.packageName}_${it.componentShort}_${it.pid}" == selectedSrvKey }
    }
    val selectedDisabled = remember(selectedDisabledKey, filteredDisabled) {
        filteredDisabled.firstOrNull { it.key == selectedDisabledKey }
    }

    val canControlService = selectedService != null &&
        state.servicesAdbActive &&
        selectedService.protectionLevel != ProtectionLevel.HARD_LOCKED

    fun guardService(srv: ServiceInfo, title: String, desc: String, action: () -> Unit) {
        if (srv.protectionLevel == ProtectionLevel.SYSTEM_WARN) {
            pendingConfirmTarget = srv.fullComponent
            pendingConfirm = Triple(title, desc, action)
        } else {
            action()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CoreColors.Bg)
    ) {
        // Win11 Header + Toolbar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Dienste",
                    color = CoreColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (state.servicesAdbActive) "${state.services.size} aktiv" else "ADB nötig",
                    color = CoreColors.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(8.dp))

            // Win11 Command Bar (Screenshot 3: Beenden, Deaktivieren, Aktivieren, Details, Neuen Task)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Win11ToolbarButton(
                    text = "Beenden",
                    icon = Icons.Rounded.Stop,
                    enabled = state.servicesSubTab == ServicesSubTab.SERVICES && canControlService,
                    tint = CoreColors.Warn,
                    onClick = {
                        val srv = selectedService ?: return@Win11ToolbarButton
                        guardService(
                            srv,
                            "System-Dienst beenden?",
                            "Sendet ein Stop-Signal (am stopservice) an ${srv.componentShort}."
                        ) { onStopService(srv.packageName, srv.componentShort) }
                    }
                )
                Win11ToolbarButton(
                    text = "Deaktivieren",
                    icon = Icons.Rounded.Block,
                    enabled = state.servicesSubTab == ServicesSubTab.SERVICES && canControlService,
                    tint = CoreColors.Purple,
                    onClick = {
                        val srv = selectedService ?: return@Win11ToolbarButton
                        guardService(
                            srv,
                            "Dienst-Komponente deaktivieren?",
                            "Deaktiviert ${srv.componentShort} gezielt (pm disable-user). Reaktivierbar unter „Deaktiviert“."
                        ) { onSetComponentDisabled(srv.packageName, srv.componentShort, srv.appLabel, true) }
                    }
                )
                Win11ToolbarButton(
                    text = "Aktivieren",
                    icon = Icons.Rounded.PlayArrow,
                    enabled = state.servicesSubTab == ServicesSubTab.DISABLED && selectedDisabled != null && state.servicesAdbActive,
                    tint = CoreColors.DiskGreen,
                    onClick = {
                        val e = selectedDisabled ?: return@Win11ToolbarButton
                        onSetComponentDisabled(e.packageName, e.componentShort, e.appLabel, false)
                        selectedDisabledKey = null
                    }
                )
                Win11ToolbarButton(
                    text = "Details",
                    icon = Icons.Rounded.Info,
                    enabled = state.servicesSubTab == ServicesSubTab.SERVICES && selectedService != null,
                    tint = CoreColors.Accent,
                    onClick = { detailService = selectedService }
                )
                Win11ToolbarButton(
                    text = "Neuen Task",
                    icon = Icons.Rounded.AddBox,
                    onClick = onOpenRunNewTask
                )
                Win11ToolbarButton(
                    text = "Aktual.",
                    icon = Icons.Rounded.Refresh,
                    onClick = onRefresh
                )
            }

            Spacer(Modifier.height(8.dp))

            // 3 kompakte Sub-Tab-Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusPill(
                    text = "Dienste (${state.services.size})",
                    accentColor = if (state.servicesSubTab == ServicesSubTab.SERVICES) CoreColors.Accent else CoreColors.TextMuted,
                    onClick = { onSubTabChange(ServicesSubTab.SERVICES) }
                )
                StatusPill(
                    text = "WakeLocks (${state.wakeLocks.size})",
                    accentColor = if (state.servicesSubTab == ServicesSubTab.WAKELOCKS) CoreColors.Warn else CoreColors.TextMuted,
                    onClick = { onSubTabChange(ServicesSubTab.WAKELOCKS) }
                )
                StatusPill(
                    text = "Deaktiviert (${state.disabledComponents.size})",
                    accentColor = if (state.servicesSubTab == ServicesSubTab.DISABLED) CoreColors.Purple else CoreColors.TextMuted,
                    onClick = { onSubTabChange(ServicesSubTab.DISABLED) }
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        // Win11 Tabellenkopf (Name | PID | Status)
        if (state.servicesSubTab != ServicesSubTab.WAKELOCKS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(CoreColors.HeaderRowBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Name", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
                if (state.servicesSubTab == ServicesSubTab.SERVICES) {
                    Text("PID", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(54.dp))
                }
                Text("Status", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(84.dp))
            }
            HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)
        }

        PullToRefreshBox(
            isRefreshing = state.isServicesRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (state.servicesSubTab) {
                ServicesSubTab.SERVICES -> {
                    if (filteredServices.isEmpty()) {
                        EmptyServicesNote(
                            if (state.servicesAdbActive) "Keine passenden laufenden Dienste."
                            else "In „ADB & Einstellungen“ verbinden, um laufende Dienste anzuzeigen."
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            itemsIndexed(
                                items = filteredServices,
                                key = { idx, it -> "${it.packageName}_${it.componentShort}_${it.pid}_$idx" }
                            ) { _, srv ->
                                val key = "${srv.packageName}_${srv.componentShort}_${srv.pid}"
                                val selected = selectedSrvKey == key
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(44.dp)
                                        .background(if (selected) CoreColors.SurfaceSelected else CoreColors.Bg)
                                        .combinedClickable(
                                            onClick = { selectedSrvKey = if (selected) null else key },
                                            onLongClick = {
                                                selectedSrvKey = key
                                                detailService = srv
                                            }
                                        ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.5.dp)
                                            .fillMaxHeight()
                                            .background(if (selected) CoreColors.Accent else Color.Transparent)
                                    )
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(horizontal = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        AsyncAppIcon(packageName = srv.packageName, loader = loadIcon, size = 20.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = srv.appLabel,
                                                    color = CoreColors.TextPrimary,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f, fill = false)
                                                )
                                                if (srv.protectionLevel == ProtectionLevel.HARD_LOCKED) {
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = CoreColors.Warn, modifier = Modifier.size(11.dp))
                                                }
                                            }
                                            Text(
                                                text = srv.componentShort,
                                                color = CoreColors.TextMuted,
                                                fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = if (srv.pid > 0) "${srv.pid}" else "--",
                                        color = CoreColors.TextSecondary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.width(54.dp)
                                    )
                                    Text(
                                        text = "Wird ausgef.",
                                        color = CoreColors.DiskGreen,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        modifier = Modifier.width(84.dp)
                                    )
                                }
                                HorizontalDivider(thickness = 0.5.dp, color = CoreColors.RowDivider)
                            }
                        }
                    }
                }

                ServicesSubTab.WAKELOCKS -> {
                    if (filteredWakeLocks.isEmpty()) {
                        EmptyServicesNote(
                            if (state.servicesAdbActive) "Keine aktiven WakeLocks / Suspend Blockers."
                            else "ADB nicht verbunden."
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            itemsIndexed(
                                items = filteredWakeLocks,
                                key = { idx, it -> "${it.name}_${it.detail}_$idx" }
                            ) { _, wl ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (wl.packageName != null) Modifier.combinedClickable(
                                                onClick = { detailWakeLock = wl }
                                            ) else Modifier
                                        ),
                                    shape = RoundedCornerShape(6.dp),
                                    color = CoreColors.Surface,
                                    border = BorderStroke(1.dp, CoreColors.Border)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (wl.packageName != null) {
                                            AsyncAppIcon(packageName = wl.packageName, loader = loadIcon, size = 26.dp)
                                            Spacer(Modifier.width(10.dp))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = wl.appLabel?.let { "$it · ${wl.name}" } ?: wl.name,
                                                color = if (wl.isSuspendBlocker) CoreColors.Accent else CoreColors.Warn,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = wl.detail,
                                                color = CoreColors.TextSecondary,
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                ServicesSubTab.DISABLED -> {
                    if (filteredDisabled.isEmpty()) {
                        EmptyServicesNote("Noch keine einzelnen Dienst-Komponenten deaktiviert.\nMarkiere einen laufenden Dienst und tippe oben auf „Deaktivieren“.")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 16.dp)
                        ) {
                            items(
                                items = filteredDisabled,
                                key = { it.key }
                            ) { entry ->
                                val selected = selectedDisabledKey == entry.key
                                DisabledServiceTableRow(
                                    entry = entry,
                                    selected = selected,
                                    loadIcon = loadIcon,
                                    onSelect = { selectedDisabledKey = if (selected) null else entry.key }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Detail-BottomSheet für Dienst
    val srv = detailService
    if (srv != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { detailService = null },
            sheetState = sheetState,
            containerColor = CoreColors.Surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncAppIcon(packageName = srv.packageName, loader = loadIcon, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(srv.appLabel, color = CoreColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text("${srv.packageName} (PID ${srv.pid})", color = CoreColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                Surface(
                    color = CoreColors.Bg,
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, CoreColors.Border)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text("Komponente:", color = CoreColors.TextMuted, fontSize = 10.5.sp)
                        Text(srv.componentShort, color = CoreColors.Accent, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        if (srv.clientPackage.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text("Client: ${srv.clientPackage}", color = CoreColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                }

                if (srv.protectionLevel == ProtectionLevel.HARD_LOCKED) {
                    Surface(
                        color = CoreColors.Warn.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, CoreColors.Warn.copy(alpha = 0.5f))
                    ) {
                        Row(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = CoreColors.Warn, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Bootloop-kritischer Kern-Dienst — hart gesperrt.", color = CoreColors.Warn, fontSize = 12.sp)
                        }
                    }
                } else if (state.servicesAdbActive) {
                    SheetActionButton("Dienst beenden (am stopservice)", Icons.Rounded.Stop, CoreColors.Warn, filled = true) {
                        guardService(srv, "System-Dienst beenden?", "Stoppt ${srv.componentShort}.") {
                            onStopService(srv.packageName, srv.componentShort)
                            detailService = null
                        }
                    }
                    SheetActionButton("Dienst-Komponente deaktivieren", Icons.Rounded.Block, CoreColors.Purple, filled = true) {
                        guardService(srv, "Dienst-Komponente deaktivieren?", "Deaktiviert ${srv.componentShort} (pm disable-user).") {
                            onSetComponentDisabled(srv.packageName, srv.componentShort, srv.appLabel, true)
                            detailService = null
                        }
                    }
                    SheetActionButton("Ganze App beenden (Force-Stop)", Icons.Rounded.StopCircle, CoreColors.Danger) {
                        guardService(srv, "System-App beenden?", "Beendet ${srv.appLabel} (${srv.packageName}).") {
                            onForceStopApp(srv.packageName)
                            detailService = null
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            SheetActionButton("Effizienzmodus", Icons.Rounded.Eco, CoreColors.DiskGreen) {
                                guardService(srv, "Effizienzmodus aktivieren?", "Schränkt Hintergrund von ${srv.packageName} ein.") {
                                    onRestrictBg(srv.packageName, true)
                                    detailService = null
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            SheetActionButton("App einfrieren", Icons.Rounded.AcUnit, CoreColors.Purple) {
                                guardService(srv, "Ganze System-App deaktivieren?", "Deaktiviert ${srv.appLabel} komplett.") {
                                    onSetAppDisabled(srv.packageName, true)
                                    detailService = null
                                }
                            }
                        }
                    }
                }

                SheetActionButton("Eigenschaften (Android App-Info)", Icons.Rounded.Info, CoreColors.TextPrimary) {
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:${srv.packageName}")
                        })
                    }
                    detailService = null
                }
            }
        }
    }

    // Detail-BottomSheet für WakeLock
    val wl = detailWakeLock
    if (wl != null && wl.packageName != null) {
        val pkg = wl.packageName
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { detailWakeLock = null },
            sheetState = sheetState,
            containerColor = CoreColors.Surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsyncAppIcon(packageName = pkg, loader = loadIcon, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(wl.appLabel ?: pkg, color = CoreColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(wl.name, color = CoreColors.Warn, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                Text(wl.detail, color = CoreColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)

                if (wl.protectionLevel != ProtectionLevel.HARD_LOCKED && state.servicesAdbActive) {
                    SheetActionButton("Task beenden (WakeLock lösen)", Icons.Rounded.StopCircle, CoreColors.Danger, filled = true) {
                        if (wl.protectionLevel == ProtectionLevel.SYSTEM_WARN) {
                            pendingConfirmTarget = pkg
                            pendingConfirm = Triple("System-App beenden?", "Beendet ${wl.appLabel ?: pkg}.") {
                                onForceStopApp(pkg)
                                detailWakeLock = null
                            }
                        } else {
                            onForceStopApp(pkg)
                            detailWakeLock = null
                        }
                    }
                    SheetActionButton("Effizienzmodus AN", Icons.Rounded.Eco, CoreColors.DiskGreen) {
                        onRestrictBg(pkg, true)
                        detailWakeLock = null
                    }
                    SheetActionButton("Effizienzmodus AUS", Icons.Rounded.Bolt, CoreColors.Accent) {
                        onRestrictBg(pkg, false)
                        detailWakeLock = null
                    }
                }
            }
        }
    }

    pendingConfirm?.let { (title, desc, action) ->
        SystemWarnConfirmDialog(
            title = title,
            targetName = pendingConfirmTarget,
            actionDescription = desc,
            onConfirm = {
                action()
                pendingConfirm = null
            },
            onDismiss = { pendingConfirm = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DisabledServiceTableRow(
    entry: DisabledComponentEntry,
    selected: Boolean,
    loadIcon: suspend (String) -> Drawable?,
    onSelect: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(44.dp)
            .background(if (selected) CoreColors.SurfaceSelected else CoreColors.Bg)
            .combinedClickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .background(if (selected) CoreColors.Accent else Color.Transparent)
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncAppIcon(packageName = entry.packageName, loader = loadIcon, size = 20.dp)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.appLabel, color = CoreColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = "${entry.packageName}/${entry.componentShort}",
                    color = CoreColors.TextMuted,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = "Deaktiviert",
            color = CoreColors.Purple,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(84.dp)
        )
    }
    HorizontalDivider(thickness = 0.5.dp, color = CoreColors.RowDivider)
}

@Composable
private fun EmptyServicesNote(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = CoreColors.TextMuted, fontSize = 12.5.sp)
    }
}
