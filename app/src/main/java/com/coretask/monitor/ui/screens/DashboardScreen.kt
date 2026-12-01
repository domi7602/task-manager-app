package com.coretask.monitor.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coretask.monitor.CoreTaskUiState
import com.coretask.monitor.data.CpuCoreInfo
import com.coretask.monitor.data.Formatters
import com.coretask.monitor.data.ThermalSensor
import com.coretask.monitor.ui.components.AnimatedMeterBar
import com.coretask.monitor.ui.components.Win11GridChart
import com.coretask.monitor.ui.components.Win11MemoryCompositionBar
import com.coretask.monitor.ui.components.Win11MiniSparkline
import com.coretask.monitor.ui.components.Win11ToolbarButton
import com.coretask.monitor.ui.theme.CoreColors
import java.util.Locale

private enum class PerfResource { CPU, RAM, GPU, NETWORK, STORAGE, POWER }

/**
 * Authentische Windows 11 Task-Manager „Leistung“-Ansicht (Screenshot 2):
 * - Mini-Sparkline-Kacheln (oben im Hochformat, links im Querformat)
 * - Großer 60-Sekunden-Kästchengitter-Graph + Win11-Detail-Metriken
 * - Echte Speicherzusammensetzung-Leiste, 8 CPU-Kerne & Thermal HAL
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    state: CoreTaskUiState,
    isWide: Boolean,
    onRefresh: () -> Unit,
    onOpenRunNewTask: () -> Unit,
    onOpenConnectionTab: () -> Unit
) {
    var selected by rememberSaveable { mutableStateOf(PerfResource.CPU) }
    val snap = state.dashboard

    val cpuPeakGHz = snap.cpu.cores.maxOfOrNull { it.curKHz } ?: 0L
    val gpuTemp = snap.thermals.firstOrNull { it.name.contains("GPU", ignoreCase = true) }?.tempC
    val cpuTemp = snap.thermals.firstOrNull { it.name.contains("CPU", ignoreCase = true) }?.tempC

    val tiles = listOf(
        TileModel(
            res = PerfResource.CPU,
            title = "CPU",
            subtitle = if (snap.adbMode) {
                "${String.format(Locale.US, "%.0f", snap.cpu.totalUsagePercent)}% ${Formatters.formatFreqKHz(cpuPeakGHz)}"
            } else "Basis",
            color = CoreColors.Accent,
            samples = state.cpuHistory,
            maxVal = 100f
        ),
        TileModel(
            res = PerfResource.RAM,
            title = "Arbeitsspeicher",
            subtitle = "${Formatters.formatKb(snap.ram.usedKb)}/${Formatters.formatKb(snap.ram.totalKb)} (${String.format(Locale.US, "%.0f", snap.ram.usedPercent)}%)",
            color = CoreColors.RamBlue,
            samples = state.ramHistory,
            maxVal = 100f
        ),
        TileModel(
            res = PerfResource.GPU,
            title = "GPU 0",
            subtitle = when {
                snap.gpu.usagePercent != null -> "${String.format(Locale.US, "%.0f", snap.gpu.usagePercent)}%${gpuTemp?.let { " (${String.format(Locale.US, "%.0f", it)} °C)" } ?: ""}"
                snap.gpu.memoryBytes > 0L -> "${Formatters.formatBytes(snap.gpu.memoryBytes)}${gpuTemp?.let { " (${String.format(Locale.US, "%.0f", it)} °C)" } ?: ""}"
                else -> "ADB nötig"
            },
            color = CoreColors.Purple,
            samples = state.gpuHistory,
            maxVal = if (snap.gpu.usagePercent != null) 100f else (state.gpuHistory.maxOrNull()?.coerceAtLeast(512f) ?: 512f)
        ),
        TileModel(
            res = PerfResource.NETWORK,
            title = snap.network.connectionType,
            subtitle = "S: ${Formatters.formatSpeed(snap.network.txBytesPerSec)} · R: ${Formatters.formatSpeed(snap.network.rxBytesPerSec)}",
            color = CoreColors.NetMagenta,
            samples = state.netHistoryKbps,
            maxVal = (state.netHistoryKbps.maxOrNull() ?: 64f).coerceAtLeast(64f)
        ),
        TileModel(
            res = PerfResource.STORAGE,
            title = "Speicher (/data)",
            subtitle = "${String.format(Locale.US, "%.0f", snap.storage.usedPercent)}% belegt",
            color = CoreColors.DiskGreen,
            samples = listOf(snap.storage.usedPercent, snap.storage.usedPercent),
            maxVal = 100f
        ),
        TileModel(
            res = PerfResource.POWER,
            title = "Akku & Temp",
            subtitle = "${snap.battery.levelPercent}% · ${String.format(Locale.US, "%.1f", snap.battery.powerWatts)} W",
            color = CoreColors.Warn,
            samples = state.batteryWattHistory,
            maxVal = (state.batteryWattHistory.maxOrNull() ?: 10f).coerceAtLeast(10f)
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CoreColors.Bg)
    ) {
        // Win11 Leistung Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Leistung",
                    color = CoreColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${snap.deviceTitle.ifEmpty { "Android" }} · ${snap.osSummary}",
                    color = CoreColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        if (isWide) {
            // Querformat: echtes Win11 Side-by-Side (Kacheln links, Detail rechts)
            Row(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .width(210.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tiles.forEach { t ->
                        Win11PerfSelectorTile(
                            model = t,
                            selected = selected == t.res,
                            fullWidth = true,
                            onClick = { selected = t.res }
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(CoreColors.Border)
                )
                PullToRefreshBox(
                    isRefreshing = state.isDashboardRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    PerformanceDetailPane(
                        selected = selected,
                        state = state,
                        cpuTemp = cpuTemp,
                        gpuTemp = gpuTemp,
                        onOpenConnectionTab = onOpenConnectionTab
                    )
                }
            }
        } else {
            // Hochformat: Kompakte Mini-Sparkline-Kacheln oben + großer Detailbereich darunter
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CoreColors.HeaderRowBg)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                tiles.forEach { t ->
                    Win11PerfSelectorTile(
                        model = t,
                        selected = selected == t.res,
                        fullWidth = false,
                        onClick = { selected = t.res }
                    )
                }
            }
            HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)
            PullToRefreshBox(
                isRefreshing = state.isDashboardRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                PerformanceDetailPane(
                    selected = selected,
                    state = state,
                    cpuTemp = cpuTemp,
                    gpuTemp = gpuTemp,
                    onOpenConnectionTab = onOpenConnectionTab
                )
            }
        }
    }
}

private data class TileModel(
    val res: PerfResource,
    val title: String,
    val subtitle: String,
    val color: Color,
    val samples: List<Float>,
    val maxVal: Float
)

@Composable
private fun Win11PerfSelectorTile(
    model: TileModel,
    selected: Boolean,
    fullWidth: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .then(if (fullWidth) Modifier.fillMaxWidth() else Modifier.width(154.dp))
            .clip(shape)
            .background(if (selected) CoreColors.SurfaceSelected else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) model.color.copy(alpha = 0.65f) else CoreColors.Border.copy(alpha = 0.6f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Win11MiniSparkline(
            samples = model.samples,
            lineColor = model.color,
            maxValue = model.maxVal
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.title,
                color = CoreColors.TextPrimary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = model.subtitle,
                color = CoreColors.TextSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PerformanceDetailPane(
    selected: PerfResource,
    state: CoreTaskUiState,
    cpuTemp: Float?,
    gpuTemp: Float?,
    onOpenConnectionTab: () -> Unit
) {
    val snap = state.dashboard

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when (selected) {
            PerfResource.CPU -> {
                item(key = "cpu_hdr") {
                    Win11PerfDetailHeader(
                        title = "CPU",
                        rightTitle = snap.cpu.socName.ifEmpty { "${snap.cpu.cores.size} Kerne" }
                    )
                }
                item(key = "cpu_chart") {
                    Win11GridChart(
                        samples = state.cpuHistory,
                        lineColor = CoreColors.Accent,
                        topLeftLabel = "% Auslastung",
                        topRightLabel = "100 %",
                        maxValue = 100f
                    )
                }
                item(key = "cpu_metrics") {
                    val curPeak = snap.cpu.cores.maxOfOrNull { it.curKHz } ?: 0L
                    val maxPeak = snap.cpu.cores.maxOfOrNull { it.maxKHz } ?: 0L
                    Win11MetricsGrid(
                        items = listOf(
                            "Auslastung" to if (snap.adbMode) String.format(Locale.US, "%.1f %%", snap.cpu.totalUsagePercent) else "ADB nötig",
                            "Spitzentakt" to Formatters.formatFreqKHz(curPeak),
                            "Maximaler Takt" to Formatters.formatFreqKHz(maxPeak),
                            "Betriebszeit" to snap.cpu.uptimeText,
                            "Load Average" to snap.cpu.loadAverage,
                            "CPU-Temp" to (cpuTemp?.let { String.format(Locale.US, "%.1f °C", it) } ?: "--")
                        )
                    )
                }
                if (snap.cpu.cores.isNotEmpty()) {
                    item(key = "cpu_cores") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Logische Prozessoren (${snap.cpu.cores.size})", color = CoreColors.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            CoreGrid(cores = snap.cpu.cores)
                        }
                    }
                }
            }

            PerfResource.RAM -> {
                val ram = snap.ram
                item(key = "ram_hdr") {
                    Win11PerfDetailHeader(
                        title = "Arbeitsspeicher",
                        rightTitle = Formatters.formatKb(ram.totalKb)
                    )
                }
                item(key = "ram_chart") {
                    Win11GridChart(
                        samples = state.ramHistory,
                        lineColor = CoreColors.RamBlue,
                        topLeftLabel = "Speichernutzung",
                        topRightLabel = Formatters.formatKb(ram.totalKb),
                        maxValue = 100f
                    )
                }
                item(key = "ram_comp") {
                    val usedRatio = if (ram.totalKb > 0) ram.usedKb.toFloat() / ram.totalKb.toFloat() else 0f
                    val cachedRatio = if (ram.totalKb > 0) ram.cachedKb.toFloat() / ram.totalKb.toFloat() else 0f
                    Win11MemoryCompositionBar(usedRatio = usedRatio, cachedRatio = cachedRatio)
                }
                item(key = "ram_metrics") {
                    Win11MetricsGrid(
                        items = listOf(
                            "In Verwendung" to "${Formatters.formatKb(ram.usedKb)} (${String.format(Locale.US, "%.0f", ram.usedPercent)}%)",
                            "Verfügbar" to Formatters.formatKb(ram.availableKb),
                            "ZRAM / Komprimiert" to if (ram.swapTotalKb > 0) "${Formatters.formatKb(ram.swapUsedKb)} / ${Formatters.formatKb(ram.swapTotalKb)}" else "--",
                            "Im Cache" to if (ram.cachedKb > 0) Formatters.formatKb(ram.cachedKb) else "--",
                            "Frei" to if (ram.freeKb > 0) Formatters.formatKb(ram.freeKb) else "--",
                            "ZRAM-Auslastung" to if (ram.swapTotalKb > 0) String.format(Locale.US, "%.0f %%", ram.swapUsedPercent) else "--"
                        )
                    )
                }
            }

            PerfResource.GPU -> {
                val gpu = snap.gpu
                item(key = "gpu_hdr") {
                    Win11PerfDetailHeader(
                        title = "GPU 0",
                        rightTitle = gpu.model.ifEmpty { "Grafikeinheit" }
                    )
                }
                if (!gpu.available) {
                    item(key = "gpu_unavail") {
                        Text(
                            text = "Verbinde in „ADB & Einstellungen“, um Live-GPU-Daten (Speicher, Treiber, Auslastung) auszulesen.",
                            color = CoreColors.TextSecondary,
                            fontSize = 12.5.sp,
                            modifier = Modifier.clickable(onClick = onOpenConnectionTab)
                        )
                    }
                } else {
                    item(key = "gpu_chart") {
                        val isPct = gpu.usagePercent != null
                        val maxVal = if (isPct) 100f else (state.gpuHistory.maxOrNull()?.times(1.3f)?.coerceAtLeast(512f) ?: 1024f)
                        Win11GridChart(
                            samples = state.gpuHistory,
                            lineColor = CoreColors.Purple,
                            topLeftLabel = if (isPct) "3D-Auslastung" else "GPU-Speichernutzung",
                            topRightLabel = if (isPct) "100 %" else "${String.format(Locale.US, "%.0f", maxVal)} MB",
                            maxValue = maxVal
                        )
                    }
                    item(key = "gpu_metrics") {
                        Win11MetricsGrid(
                            items = listOf(
                                "Auslastung" to (gpu.usagePercent?.let { String.format(Locale.US, "%.1f %%", it) } ?: "via RAM"),
                                "GPU-Speicher" to if (gpu.memoryBytes > 0L) Formatters.formatBytes(gpu.memoryBytes) else "--",
                                "GPU-Temperatur" to (gpuTemp?.let { String.format(Locale.US, "%.1f °C", it) } ?: "--"),
                                "Aktive Prozesse" to if (gpu.activeProcesses > 0) "${gpu.activeProcesses}" else "--",
                                "Aktueller Takt" to if (gpu.curFreqMhz > 0) "${gpu.curFreqMhz} MHz" else "--",
                                "Maximaler Takt" to if (gpu.maxFreqMhz > 0) "${gpu.maxFreqMhz} MHz" else "--"
                            )
                        )
                    }
                }
            }

            PerfResource.NETWORK -> {
                val net = snap.network
                val peakKbps = (state.netHistoryKbps.maxOrNull() ?: 64f).coerceAtLeast(64f)
                item(key = "net_hdr") {
                    Win11PerfDetailHeader(
                        title = net.connectionType,
                        rightTitle = net.detail.ifEmpty { "Netzwerkadapter" }
                    )
                }
                item(key = "net_chart") {
                    Win11GridChart(
                        samples = state.netHistoryKbps,
                        lineColor = CoreColors.NetMagenta,
                        topLeftLabel = "Durchsatz (Senden & Empfangen)",
                        topRightLabel = Formatters.formatSpeed((peakKbps * 1024f).toLong()),
                        maxValue = peakKbps
                    )
                }
                item(key = "net_metrics") {
                    Win11MetricsGrid(
                        items = listOf(
                            "Empfangen (Down)" to Formatters.formatSpeed(net.rxBytesPerSec),
                            "Senden (Up)" to Formatters.formatSpeed(net.txBytesPerSec),
                            "Verbindungstyp" to net.connectionType,
                            "Details" to net.detail.ifEmpty { "--" }
                        )
                    )
                }
            }

            PerfResource.STORAGE -> {
                val st = snap.storage
                item(key = "st_hdr") {
                    Win11PerfDetailHeader(
                        title = "Datenträger 0 (/data)",
                        rightTitle = Formatters.formatBytes(st.totalBytes)
                    )
                }
                item(key = "st_bar") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Belegung: ${String.format(Locale.US, "%.1f %%", st.usedPercent)}",
                            color = CoreColors.TextSecondary,
                            fontSize = 12.sp
                        )
                        AnimatedMeterBar(
                            percent = st.usedPercent,
                            color = CoreColors.DiskGreen,
                            height = 14.dp
                        )
                    }
                }
                item(key = "st_metrics") {
                    Win11MetricsGrid(
                        items = listOf(
                            "Belegt" to Formatters.formatBytes(st.usedBytes),
                            "Frei verfügbar" to Formatters.formatBytes(st.freeBytes),
                            "Gesamtkapazität" to Formatters.formatBytes(st.totalBytes),
                            "Partition" to "/data (UFS / Flash)"
                        )
                    )
                }
            }

            PerfResource.POWER -> {
                val bat = snap.battery
                val maxW = (state.batteryWattHistory.maxOrNull()?.times(1.25f) ?: 12f).coerceAtLeast(10f)
                item(key = "pwr_hdr") {
                    Win11PerfDetailHeader(
                        title = "Akku & Sensoren",
                        rightTitle = "${bat.levelPercent} % · ${bat.plugLabel}"
                    )
                }
                item(key = "pwr_chart") {
                    Win11GridChart(
                        samples = state.batteryWattHistory,
                        lineColor = CoreColors.Warn,
                        topLeftLabel = "Leistungsaufnahme (Watt)",
                        topRightLabel = String.format(Locale.US, "%.1f W", maxW),
                        maxValue = maxW
                    )
                }
                item(key = "pwr_metrics") {
                    Win11MetricsGrid(
                        items = listOf(
                            "Leistung" to String.format(Locale.US, "%.2f W", bat.powerWatts),
                            "Stromstärke" to String.format(Locale.US, "%.0f mA", bat.currentMa),
                            "Spannung" to String.format(Locale.US, "%.2f V", bat.voltageMv / 1000f),
                            "Akku-Temp" to String.format(Locale.US, "%.1f °C", bat.tempC),
                            "Ladung" to if (bat.chargeCounterMah > 0) "${bat.chargeCounterMah} mAh" else "--",
                            "Thermal-Status" to when (snap.thermalStatus) {
                                0 -> "Kein Throttling"
                                1 -> "Leicht erhöht"
                                2 -> "Moderat"
                                3 -> "Throttling"
                                else -> "Kritisch"
                            }
                        )
                    )
                }
                if (snap.thermals.isNotEmpty()) {
                    item(key = "pwr_thermals") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Thermal HAL Sensoren (${snap.thermals.size})", color = CoreColors.TextSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            ThermalGrid(sensors = snap.thermals)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Win11PerfDetailHeader(title: String, rightTitle: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = title,
            color = CoreColors.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = rightTitle,
            color = CoreColors.TextSecondary,
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun Win11MetricsGrid(items: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                pair.forEach { (label, value) ->
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, color = CoreColors.TextMuted, fontSize = 11.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = value,
                            color = CoreColors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun CoreGrid(cores: List<CpuCoreInfo>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        cores.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { core ->
                    val col = CoreColors.loadColor(core.usagePercent)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CoreColors.Surface)
                            .border(1.dp, CoreColors.Border, RoundedCornerShape(6.dp))
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("CPU ${core.id}", color = CoreColors.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = String.format(Locale.US, "%.0f%%", core.usagePercent),
                                color = col,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        val maxStr = if (core.maxKHz > 0) " / ${Formatters.formatFreqKHz(core.maxKHz)}" else ""
                        Text(
                            text = "${Formatters.formatFreqKHz(core.curKHz)}$maxStr",
                            color = CoreColors.TextPrimary,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        AnimatedMeterBar(percent = core.usagePercent, color = col, height = 3.5.dp)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ThermalGrid(sensors: List<ThermalSensor>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        sensors.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { s ->
                    val color = CoreColors.tempColor(s.tempC, s.throttlingLimitC)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(CoreColors.Surface)
                            .border(1.dp, CoreColors.Border, RoundedCornerShape(6.dp))
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = s.name.replace("POWER_AMPLIFIER", "PA"),
                                color = CoreColors.TextSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f °C", s.tempC),
                                color = color,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        if (s.throttlingLimitC != null) {
                            Text(
                                text = "Limit ${String.format(Locale.US, "%.0f", s.throttlingLimitC)} °C",
                                color = CoreColors.TextMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}
