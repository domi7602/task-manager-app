package com.coretask.monitor.ui.screens

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coretask.monitor.CoreTaskUiState
import com.coretask.monitor.ProcessSort
import com.coretask.monitor.data.Formatters
import com.coretask.monitor.data.ProcessDetail
import com.coretask.monitor.data.ProcessInfo
import com.coretask.monitor.data.ProtectionLevel
import com.coretask.monitor.ui.components.AsyncAppIcon
import com.coretask.monitor.ui.components.SheetActionButton
import com.coretask.monitor.ui.components.SystemWarnConfirmDialog
import com.coretask.monitor.ui.components.Win11ToolbarButton
import com.coretask.monitor.ui.theme.CoreColors
import java.util.Locale

/**
 * Windows 11 Task-Manager „Prozesse“-Ansicht:
 * - Win11 Top-Toolbar (Neuen Task, Task beenden, Effizienzmodus, Details)
 * - Tabellenkopf mit Gesamt-% (CPU / Arbeitsspeicher) & Sortierindikator
 * - Gruppiert in „Apps (N)“ & „Hintergrundprozesse (N)“
 * - Blaue Windows-11-Heatmap-Zellen für CPU & Arbeitsspeicher
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProcessesScreen(
    state: CoreTaskUiState,
    onSortChange: (ProcessSort) -> Unit,
    onRefresh: () -> Unit,
    onOpenRunNewTask: () -> Unit,
    loadIcon: suspend (String) -> Drawable?,
    onInspectDetail: suspend (Int, String) -> ProcessDetail?,
    onForceStop: (String) -> Unit,
    onRestrictBg: (String, Boolean) -> Unit,
    onSetDisabled: (String, Boolean) -> Unit
) {
    val ctx = LocalContext.current
    var selectedKey by remember { mutableStateOf<String?>(null) }
    var detailSheetProc by remember { mutableStateOf<ProcessInfo?>(null) }
    var appsExpanded by remember { mutableStateOf(true) }
    var bgExpanded by remember { mutableStateOf(true) }
    var pendingConfirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var pendingTargetPkg by remember { mutableStateOf("") }

    val runningOnly = remember(state.processes, state.globalSearch, state.processSort) {
        val query = state.globalSearch.trim().lowercase()
        val active = state.processes.filter { !it.isDisabled || it.pid > 0 }
        val searched = if (query.isEmpty()) active else active.filter {
            it.label.lowercase().contains(query) ||
                it.processName.lowercase().contains(query) ||
                it.pid.toString() == query
        }
        when (state.processSort) {
            ProcessSort.RAM -> searched.sortedByDescending { if (it.pssKb > 0) it.pssKb else it.rssKb }
            ProcessSort.CPU -> searched.sortedWith(compareByDescending<ProcessInfo> { it.cpuPercent }.thenByDescending { it.pssKb })
            ProcessSort.NAME -> searched.sortedBy { it.label.lowercase() }
        }
    }

    val userApps = remember(runningOnly) { runningOnly.filter { it.isUserApp } }
    val bgProcesses = remember(runningOnly) { runningOnly.filter { !it.isUserApp } }

    val maxRamKb = remember(runningOnly) {
        runningOnly.maxOfOrNull { if (it.pssKb > 0) it.pssKb else it.rssKb }?.coerceAtLeast(100_000L) ?: 300_000L
    }

    val selectedProc = remember(selectedKey, runningOnly) {
        runningOnly.firstOrNull { "${it.pid}_${it.processName}" == selectedKey }
    }

    val canControlSelected = selectedProc != null &&
        state.processesAdbActive &&
        selectedProc.packageName.contains('.') &&
        selectedProc.protectionLevel != ProtectionLevel.HARD_LOCKED

    fun triggerGuarded(proc: ProcessInfo, title: String, desc: String, action: () -> Unit) {
        if (proc.protectionLevel == ProtectionLevel.SYSTEM_WARN) {
            pendingTargetPkg = proc.packageName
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
        // Win11 Header + Aktionsleiste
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
                    text = "Prozesse",
                    color = CoreColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (state.processesAdbActive) "${runningOnly.size} aktiv" else "Basis-Modus",
                    color = CoreColors.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(8.dp))

            // Win11 Command Bar (horizontal scrollbar für schmale Displays)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Win11ToolbarButton(
                    text = "Neuen Task",
                    icon = Icons.Rounded.AddBox,
                    enabled = true,
                    onClick = onOpenRunNewTask
                )
                Win11ToolbarButton(
                    text = "Task beenden",
                    icon = Icons.Rounded.Cancel,
                    enabled = canControlSelected,
                    tint = CoreColors.Danger,
                    onClick = {
                        val p = selectedProc ?: return@Win11ToolbarButton
                        triggerGuarded(
                            p,
                            "System-Task beenden?",
                            "Beendet ${p.label} (${p.packageName}) sofort per Force-Stop."
                        ) {
                            onForceStop(p.packageName)
                            selectedKey = null
                        }
                    }
                )
                Win11ToolbarButton(
                    text = "Effizienzmodus",
                    icon = Icons.Rounded.Eco,
                    enabled = canControlSelected,
                    tint = CoreColors.DiskGreen,
                    onClick = {
                        val p = selectedProc ?: return@Win11ToolbarButton
                        triggerGuarded(
                            p,
                            "Effizienzmodus aktivieren?",
                            "Schränkt Hintergrund-Aktivität von ${p.label} ein (Standby: Restricted)."
                        ) { onRestrictBg(p.packageName, true) }
                    }
                )
                Win11ToolbarButton(
                    text = "Details",
                    icon = Icons.Rounded.Info,
                    enabled = selectedProc != null,
                    tint = CoreColors.Accent,
                    onClick = { detailSheetProc = selectedProc }
                )
                Win11ToolbarButton(
                    text = "Aktual.",
                    icon = Icons.Rounded.Refresh,
                    enabled = true,
                    onClick = onRefresh
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        // Win11 Tabellenkopf mit Gesamt-% (wie Screenshot 1)
        val snap = state.dashboard
        val cpuTotalLabel = if (snap.adbMode) "${String.format(Locale.US, "%.0f", snap.cpu.totalUsagePercent)}%" else "--"
        val ramTotalLabel = "${String.format(Locale.US, "%.0f", snap.ram.usedPercent)}%"

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .background(CoreColors.HeaderRowBg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Spalte: Name
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(
                        if (state.processSort == ProcessSort.NAME) {
                            Modifier.border(1.dp, CoreColors.TextMuted.copy(alpha = 0.5f))
                        } else Modifier
                    )
                    .clickable { onSortChange(ProcessSort.NAME) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                Text(
                    text = if (state.processSort == ProcessSort.NAME) "Name ▲" else "Name",
                    color = CoreColors.TextSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }

            // Spalte: CPU %
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .fillMaxHeight()
                    .border(
                        width = if (state.processSort == ProcessSort.CPU) 1.dp else 0.5.dp,
                        color = if (state.processSort == ProcessSort.CPU) CoreColors.Accent else CoreColors.Border
                    )
                    .clickable { onSortChange(ProcessSort.CPU) }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = cpuTotalLabel,
                    color = CoreColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = if (state.processSort == ProcessSort.CPU) "CPU ▼" else "CPU",
                    color = CoreColors.TextSecondary,
                    fontSize = 10.sp
                )
            }

            // Spalte: Arbeitsspeicher
            Column(
                modifier = Modifier
                    .width(88.dp)
                    .fillMaxHeight()
                    .border(
                        width = if (state.processSort == ProcessSort.RAM) 1.dp else 0.5.dp,
                        color = if (state.processSort == ProcessSort.RAM) CoreColors.Accent else CoreColors.Border
                    )
                    .clickable { onSortChange(ProcessSort.RAM) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = ramTotalLabel,
                    color = CoreColors.TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = if (state.processSort == ProcessSort.RAM) "RAM ▼" else "RAM",
                    color = CoreColors.TextSecondary,
                    fontSize = 10.sp
                )
            }
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        PullToRefreshBox(
            isRefreshing = state.isProcessesRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (!state.hasLoadedProcessesOnce && runningOnly.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        color = CoreColors.Accent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("Lade Prozesse…", color = CoreColors.TextSecondary, fontSize = 12.5.sp)
                }
            } else if (runningOnly.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Keine passenden Prozesse gefunden.", color = CoreColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    // Gruppe 1: Apps (N)
                    if (userApps.isNotEmpty()) {
                        item(key = "hdr_apps") {
                            Win11GroupHeader(
                                title = "Apps (${userApps.size})",
                                expanded = appsExpanded,
                                onToggle = { appsExpanded = !appsExpanded }
                            )
                        }
                        if (appsExpanded) {
                            items(
                                items = userApps,
                                key = { "app_${it.pid}_${it.processName}" }
                            ) { proc ->
                                val key = "${proc.pid}_${proc.processName}"
                                Win11ProcessRow(
                                    proc = proc,
                                    selected = selectedKey == key,
                                    maxRamKb = maxRamKb,
                                    adbMode = state.processesAdbActive,
                                    loadIcon = loadIcon,
                                    onSelect = { selectedKey = if (selectedKey == key) null else key },
                                    onOpenDetails = {
                                        selectedKey = key
                                        detailSheetProc = proc
                                    }
                                )
                            }
                        }
                    }

                    // Gruppe 2: Hintergrundprozesse (N)
                    if (bgProcesses.isNotEmpty()) {
                        item(key = "hdr_bg") {
                            Win11GroupHeader(
                                title = "Hintergrundprozesse (${bgProcesses.size})",
                                expanded = bgExpanded,
                                onToggle = { bgExpanded = !bgExpanded }
                            )
                        }
                        if (bgExpanded) {
                            items(
                                items = bgProcesses,
                                key = { "bg_${it.pid}_${it.processName}" }
                            ) { proc ->
                                val key = "${proc.pid}_${proc.processName}"
                                Win11ProcessRow(
                                    proc = proc,
                                    selected = selectedKey == key,
                                    maxRamKb = maxRamKb,
                                    adbMode = state.processesAdbActive,
                                    loadIcon = loadIcon,
                                    onSelect = { selectedKey = if (selectedKey == key) null else key },
                                    onOpenDetails = {
                                        selectedKey = key
                                        detailSheetProc = proc
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Ausführliches Prozess-Details BottomSheet (über „Details“ oder langes Drücken)
    val proc = detailSheetProc
    if (proc != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var detail by remember(proc.pid, proc.processName) { mutableStateOf<ProcessDetail?>(null) }
        var loadingDetail by remember(proc.pid, proc.processName) { mutableStateOf(state.processesAdbActive) }

        LaunchedEffect(proc.pid, proc.processName, state.processesAdbActive) {
            if (state.processesAdbActive) {
                loadingDetail = true
                detail = onInspectDetail(proc.pid, proc.processName)
                loadingDetail = false
            }
        }

        ModalBottomSheet(
            onDismissRequest = { detailSheetProc = null },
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
                    AsyncAppIcon(packageName = proc.packageName, loader = loadIcon, size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(proc.label, color = CoreColors.TextPrimary, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (proc.pid > 0) "${proc.processName} (PID ${proc.pid})" else proc.packageName,
                            color = CoreColors.TextSecondary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                when (proc.protectionLevel) {
                    ProtectionLevel.HARD_LOCKED -> {
                        Surface(
                            color = CoreColors.Warn.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, CoreColors.Warn.copy(alpha = 0.5f))
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = CoreColors.Warn, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Bootloop-kritischer Kernprozess — destruktive Aktionen sind hart gesperrt.",
                                    color = CoreColors.Warn,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                    ProtectionLevel.SYSTEM_WARN -> {
                        Surface(
                            color = CoreColors.Danger.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(1.dp, CoreColors.Danger.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "Systemprozess — destruktive Aktionen erfordern eine Sicherheits-Bestätigung.",
                                color = CoreColors.Danger,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    ProtectionLevel.NONE -> Unit
                }

                Surface(
                    color = CoreColors.Bg,
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, CoreColors.Border)
                ) {
                    val text = when {
                        !state.processesAdbActive -> "Für RAM-Aufschlüsselung, Standby-Bucket & Aktionen in „ADB & Einstellungen“ verbinden."
                        loadingDetail -> "Lade RAM-Aufschlüsselung & Standby-Bucket…"
                        detail != null -> buildString {
                            val d = detail!!
                            if (d.totalPssKb > 0 || d.totalRssKb > 0) {
                                appendLine("TOTAL PSS:   ${Formatters.formatKb(d.totalPssKb)}  (echter Anteil)")
                                appendLine("TOTAL RSS:   ${Formatters.formatKb(d.totalRssKb)}  (inkl. Shared)")
                                appendLine("ZRAM Swap:   ${Formatters.formatKb(d.totalSwapPssKb)}")
                                appendLine("Grafik GPU:  ${Formatters.formatKb(d.graphicsKb)}")
                                appendLine("Native/Java: ${Formatters.formatKb(d.nativeHeapKb)} / ${Formatters.formatKb(d.javaHeapKb)}")
                                appendLine("Views/Act.:  ${d.viewsCount} / ${d.activitiesCount}")
                            }
                            appendLine("Standby:     ${d.standbyBucket}")
                            append("Effizienz:   ${if (d.isBgRestricted) "Aktiv (Hintergrund eingeschränkt)" else "Aus (Hintergrund erlaubt)"}")
                        }
                        else -> "Keine Detaildaten verfügbar."
                    }
                    Text(
                        text = text,
                        color = CoreColors.Accent,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().padding(12.dp)
                    )
                }

                val canControl = state.processesAdbActive &&
                    proc.packageName.contains('.') &&
                    proc.protectionLevel != ProtectionLevel.HARD_LOCKED

                if (canControl) {
                    SheetActionButton(
                        text = "Task beenden (Force-Stop)",
                        icon = Icons.Rounded.StopCircle,
                        accentColor = CoreColors.Danger,
                        filled = true
                    ) {
                        triggerGuarded(
                            proc,
                            "System-Task beenden?",
                            "Beendet ${proc.label} (${proc.packageName}) sofort per am force-stop."
                        ) {
                            onForceStop(proc.packageName)
                            detailSheetProc = null
                            selectedKey = null
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            SheetActionButton(
                                text = "Effizienzmodus AN",
                                icon = Icons.Rounded.Eco,
                                accentColor = CoreColors.DiskGreen
                            ) {
                                triggerGuarded(
                                    proc,
                                    "Effizienzmodus aktivieren?",
                                    "Blockiert Hintergrund-Aktivität & setzt Standby-Bucket auf Restricted."
                                ) {
                                    onRestrictBg(proc.packageName, true)
                                    detailSheetProc = null
                                }
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            SheetActionButton(
                                text = "Effizienzmodus AUS",
                                icon = Icons.Rounded.Bolt,
                                accentColor = CoreColors.Accent
                            ) {
                                onRestrictBg(proc.packageName, false)
                                detailSheetProc = null
                            }
                        }
                    }

                    SheetActionButton(
                        text = if (proc.isDisabled) "App aktivieren (pm enable)" else "App deaktivieren / einfrieren",
                        icon = if (proc.isDisabled) Icons.Rounded.PlayArrow else Icons.Rounded.AcUnit,
                        accentColor = if (proc.isDisabled) CoreColors.DiskGreen else CoreColors.Purple
                    ) {
                        if (proc.isDisabled) {
                            onSetDisabled(proc.packageName, false)
                            detailSheetProc = null
                        } else {
                            triggerGuarded(
                                proc,
                                "System-App deaktivieren?",
                                "Deaktiviert ${proc.label} (${proc.packageName}) komplett für Benutzer 0."
                            ) {
                                onSetDisabled(proc.packageName, true)
                                detailSheetProc = null
                                selectedKey = null
                            }
                        }
                    }
                }

                if (proc.packageName.contains('.')) {
                    SheetActionButton(
                        text = "Eigenschaften (Android App-Info)",
                        icon = Icons.Rounded.Info,
                        accentColor = CoreColors.TextPrimary
                    ) {
                        runCatching {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.parse("package:${proc.packageName}")
                            })
                        }
                        detailSheetProc = null
                    }
                }
            }
        }
    }

    pendingConfirm?.let { (title, desc, action) ->
        SystemWarnConfirmDialog(
            title = title,
            targetName = pendingTargetPkg,
            actionDescription = desc,
            onConfirm = {
                action()
                pendingConfirm = null
            },
            onDismiss = { pendingConfirm = null }
        )
    }
}

@Composable
private fun Win11GroupHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(CoreColors.GroupHeaderBg)
            .clickable(onClick = onToggle)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess,
            contentDescription = null,
            tint = CoreColors.TextSecondary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            color = CoreColors.TextPrimary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Win11ProcessRow(
    proc: ProcessInfo,
    selected: Boolean,
    maxRamKb: Long,
    adbMode: Boolean,
    loadIcon: suspend (String) -> Drawable?,
    onSelect: () -> Unit,
    onOpenDetails: () -> Unit
) {
    val primaryKb = if (proc.pssKb > 0) proc.pssKb else proc.rssKb
    val cpuIntensity = (proc.cpuPercent / 35f).coerceIn(0f, 1f)
    val ramIntensity = (primaryKb.toFloat() / maxRamKb.toFloat()).coerceIn(0f, 1f)

    val rowBg = if (selected) CoreColors.SurfaceSelected else CoreColors.Bg

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(rowBg)
            .combinedClickable(
                onClick = onSelect,
                onLongClick = onOpenDetails
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Linker Auswahl-Indikator
        Box(
            modifier = Modifier
                .width(2.5.dp)
                .fillMaxHeight()
                .background(if (selected) CoreColors.Accent else Color.Transparent)
        )

        // Spalte: Icon + Name (+ kleiner PID/Schutz-Untertitel)
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncAppIcon(packageName = proc.packageName, loader = loadIcon, size = 22.dp)
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = proc.label,
                        color = CoreColors.TextPrimary,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (proc.protectionLevel == ProtectionLevel.HARD_LOCKED) {
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Gesperrt",
                            tint = CoreColors.Warn,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
                Text(
                    text = if (proc.pid > 0) "PID ${proc.pid}" else proc.packageName,
                    color = CoreColors.TextMuted,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Spalte: CPU Heatmap-Zelle (authentisches Win11-Blau — Dark & Light!)
        Box(
            modifier = Modifier
                .width(64.dp)
                .fillMaxHeight()
                .background(if (adbMode) CoreColors.heatmapBlue(cpuIntensity) else CoreColors.HeatmapEmpty)
                .border(0.5.dp, CoreColors.HeatmapBorder)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = if (adbMode) {
                    if (proc.cpuPercent >= 0.05f) String.format(Locale.US, "%.1f%%", proc.cpuPercent) else "0%"
                } else "--",
                color = CoreColors.TextPrimary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.End
            )
        }

        // Spalte: Arbeitsspeicher Heatmap-Zelle (authentisches Win11-Blau — Dark & Light!)
        Box(
            modifier = Modifier
                .width(88.dp)
                .fillMaxHeight()
                .background(if (primaryKb > 0) CoreColors.heatmapBlue(ramIntensity) else CoreColors.HeatmapEmpty)
                .border(0.5.dp, CoreColors.HeatmapBorder)
                .padding(horizontal = 7.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = if (primaryKb > 0) Formatters.formatKb(primaryKb) else "Basis",
                color = CoreColors.TextPrimary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.End,
                maxLines = 1
            )
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = CoreColors.RowDivider)
}
