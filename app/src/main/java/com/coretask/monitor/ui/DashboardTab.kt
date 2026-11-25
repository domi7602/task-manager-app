package com.coretask.monitor.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.coretask.monitor.data.CpuCoreInfo
import com.coretask.monitor.data.DashboardSnapshot
import com.coretask.monitor.data.Formatters
import com.coretask.monitor.data.ThermalSensor

/**
 * Live-Dashboard: 8 CPU-Kerne + Verlaufsgraph, RAM & ZRAM, alle Thermal-HAL-Sensoren,
 * Akku (Watt/mA/V/°C) und Speicher.
 */
class DashboardTab(
    private val ctx: Context,
    private val onOpenConnectionTab: () -> Unit
) {
    val rootView: ScrollView

    private val deviceTitleView: TextView
    private val osSummaryView: TextView
    private val modeBadgeView: TextView

    // CPU
    private val cpuTotalPctView: TextView
    private val cpuMetaView: TextView
    private val cpuChart: SparklineChartView
    private val coresContainer: LinearLayout
    private val coreRowViews = mutableListOf<CoreTile>()

    // RAM & ZRAM
    private val ramHeadlineView: TextView
    private val ramSubView: TextView
    private val ramMeter: HorizontalMeterView
    private val zramHeadlineView: TextView
    private val zramMeter: HorizontalMeterView
    private val zramContainer: LinearLayout

    // Thermal
    private val thermalStatusView: TextView
    private val thermalGrid: LinearLayout

    // Battery & Storage
    private val batteryHeadlineView: TextView
    private val batterySubView: TextView
    private val batteryMeter: HorizontalMeterView
    private val storageHeadlineView: TextView
    private val storageMeter: HorizontalMeterView

    private data class CoreTile(
        val title: TextView,
        val freq: TextView,
        val pct: TextView,
        val meter: HorizontalMeterView
    )

    init {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = CoreTheme.dp(ctx, 14)
            setPadding(p, CoreTheme.dp(ctx, 8), p, CoreTheme.dp(ctx, 20))
        }

        // 1) Kopfzeile (Gerät + Modus-Badge)
        val headerCard = CoreTheme.card(ctx, 14)
        val topRow = CoreTheme.row(ctx)
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        deviceTitleView = CoreTheme.label(ctx, "CoreTask", sizeSp = 17f, bold = true)
        osSummaryView = CoreTheme.label(ctx, "Lade Systemdaten…", sizeSp = 12f, color = CoreTheme.TEXT_SECONDARY)
        titleCol.addView(deviceTitleView)
        titleCol.addView(osSummaryView)

        modeBadgeView = CoreTheme.pillBadge(ctx, "BASIS-MODUS", CoreTheme.WARN).apply {
            setOnClickListener { onOpenConnectionTab() }
        }
        topRow.addView(titleCol)
        topRow.addView(modeBadgeView)
        headerCard.addView(topRow)
        content.addView(headerCard)

        // 2) CPU-Karte
        val cpuCard = CoreTheme.card(ctx, 14)
        val cpuHeader = CoreTheme.row(ctx)
        cpuHeader.addView(CoreTheme.sectionTitle(ctx, "CPU & Kerne").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        cpuTotalPctView = CoreTheme.label(ctx, "-- %", sizeSp = 20f, color = CoreTheme.ACCENT, bold = true, mono = true)
        cpuHeader.addView(cpuTotalPctView)
        cpuCard.addView(cpuHeader)

        cpuMetaView = CoreTheme.label(ctx, "Load: -- · Uptime: --", sizeSp = 11.5f, color = CoreTheme.TEXT_SECONDARY, mono = true)
        cpuCard.addView(cpuMetaView)
        cpuCard.addView(CoreTheme.spacer(ctx, 8))

        cpuChart = SparklineChartView(ctx, CoreTheme.ACCENT).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 74))
        }
        cpuCard.addView(cpuChart)
        cpuCard.addView(CoreTheme.spacer(ctx, 10))

        coresContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        cpuCard.addView(coresContainer)
        content.addView(cpuCard)

        // 3) RAM & ZRAM
        val ramCard = CoreTheme.card(ctx, 14)
        val ramTop = CoreTheme.row(ctx)
        ramTop.addView(CoreTheme.sectionTitle(ctx, "Arbeitsspeicher (RAM)").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        ramHeadlineView = CoreTheme.label(ctx, "-- / --", sizeSp = 14f, color = CoreTheme.CYAN, bold = true, mono = true)
        ramTop.addView(ramHeadlineView)
        ramCard.addView(ramTop)
        ramCard.addView(CoreTheme.spacer(ctx, 6))

        ramMeter = HorizontalMeterView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 8))
        }
        ramCard.addView(ramMeter)
        ramCard.addView(CoreTheme.spacer(ctx, 6))
        ramSubView = CoreTheme.label(ctx, "Verfügbar: -- · Cached: --", sizeSp = 11.5f, color = CoreTheme.TEXT_SECONDARY, mono = true)
        ramCard.addView(ramSubView)

        zramContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        zramContainer.addView(CoreTheme.spacer(ctx, 10))
        val zramTop = CoreTheme.row(ctx)
        zramTop.addView(CoreTheme.sectionTitle(ctx, "ZRAM / Swap").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        zramHeadlineView = CoreTheme.label(ctx, "-- / --", sizeSp = 12.5f, color = CoreTheme.PURPLE, bold = true, mono = true)
        zramTop.addView(zramHeadlineView)
        zramContainer.addView(zramTop)
        zramContainer.addView(CoreTheme.spacer(ctx, 5))
        zramMeter = HorizontalMeterView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 6))
        }
        zramContainer.addView(zramMeter)
        ramCard.addView(zramContainer)
        content.addView(ramCard)

        // 4) Thermal-Sensoren (HAL)
        val thermCard = CoreTheme.card(ctx, 14)
        val thermTop = CoreTheme.row(ctx)
        thermTop.addView(CoreTheme.sectionTitle(ctx, "Temperaturen (Thermal HAL)").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        thermalStatusView = CoreTheme.label(ctx, "Status: OK", sizeSp = 11.5f, color = CoreTheme.ACCENT, bold = true)
        thermTop.addView(thermalStatusView)
        thermCard.addView(thermTop)
        thermCard.addView(CoreTheme.spacer(ctx, 8))
        thermalGrid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        thermCard.addView(thermalGrid)
        content.addView(thermCard)

        // 5) Akku & Speicher
        val powerCard = CoreTheme.card(ctx, 14)
        val batTop = CoreTheme.row(ctx)
        batTop.addView(CoreTheme.sectionTitle(ctx, "Akku & Leistung").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        batteryHeadlineView = CoreTheme.label(ctx, "-- %", sizeSp = 15f, color = CoreTheme.ACCENT, bold = true, mono = true)
        batTop.addView(batteryHeadlineView)
        powerCard.addView(batTop)
        powerCard.addView(CoreTheme.spacer(ctx, 6))
        batteryMeter = HorizontalMeterView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 7))
        }
        powerCard.addView(batteryMeter)
        powerCard.addView(CoreTheme.spacer(ctx, 6))
        batterySubView = CoreTheme.label(ctx, "-- W · -- mA · -- V · -- °C", sizeSp = 11.5f, color = CoreTheme.TEXT_SECONDARY, mono = true)
        powerCard.addView(batterySubView)

        powerCard.addView(CoreTheme.spacer(ctx, 12))
        val storTop = CoreTheme.row(ctx)
        storTop.addView(CoreTheme.sectionTitle(ctx, "Interner Speicher (/data)").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        storageHeadlineView = CoreTheme.label(ctx, "-- / --", sizeSp = 12.5f, color = CoreTheme.TEXT_PRIMARY, bold = true, mono = true)
        storTop.addView(storageHeadlineView)
        powerCard.addView(storTop)
        powerCard.addView(CoreTheme.spacer(ctx, 5))
        storageMeter = HorizontalMeterView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 6))
        }
        powerCard.addView(storageMeter)
        content.addView(powerCard)

        rootView = ScrollView(ctx).apply {
            setBackgroundColor(CoreTheme.BG)
            addView(content)
        }
    }

    fun update(snap: DashboardSnapshot) {
        deviceTitleView.text = snap.deviceTitle.ifEmpty { "Android-Gerät" }
        osSummaryView.text = snap.osSummary

        val badgeColor = if (snap.adbMode) CoreTheme.ACCENT else CoreTheme.WARN
        modeBadgeView.text = if (snap.adbMode) "ADB LIVE" else "BASIS · KOPPELN"
        modeBadgeView.setTextColor(badgeColor)
        modeBadgeView.background = CoreTheme.roundedBg(
            ctx,
            android.graphics.Color.argb(38, android.graphics.Color.red(badgeColor), android.graphics.Color.green(badgeColor), android.graphics.Color.blue(badgeColor)),
            radiusDp = 20,
            strokeColor = badgeColor
        )

        // CPU
        val cpuPct = snap.cpu.totalUsagePercent
        cpuTotalPctView.text = if (snap.adbMode) String.format("%.1f %%", cpuPct) else "Basis"
        cpuTotalPctView.setTextColor(if (snap.adbMode) CoreTheme.loadColor(cpuPct) else CoreTheme.TEXT_SECONDARY)
        if (snap.adbMode) cpuChart.addSample(cpuPct)

        val socPart = if (snap.cpu.socName.isNotEmpty()) "${snap.cpu.socName} · " else ""
        cpuMetaView.text = "${socPart}Load: ${snap.cpu.loadAverage} · Up: ${snap.cpu.uptimeText}"
        renderCores(snap.cpu.cores)

        // RAM & ZRAM
        val ram = snap.ram
        ramHeadlineView.text = "${Formatters.formatKb(ram.usedKb)} / ${Formatters.formatKb(ram.totalKb)} (${String.format("%.0f", ram.usedPercent)}%)"
        ramMeter.setProgress(ram.usedPercent, CoreTheme.CYAN)
        ramSubView.text = buildString {
            append("Verfügbar: ${Formatters.formatKb(ram.availableKb)}")
            if (ram.cachedKb > 0) append(" · Cached: ${Formatters.formatKb(ram.cachedKb)}")
            if (ram.freeKb > 0) append(" · Frei: ${Formatters.formatKb(ram.freeKb)}")
        }

        if (ram.swapTotalKb > 0) {
            zramContainer.visibility = View.VISIBLE
            zramHeadlineView.text = "${Formatters.formatKb(ram.swapUsedKb)} / ${Formatters.formatKb(ram.swapTotalKb)} (${String.format("%.0f", ram.swapUsedPercent)}%)"
            zramMeter.setProgress(ram.swapUsedPercent, CoreTheme.PURPLE)
        } else {
            zramContainer.visibility = View.GONE
        }

        // Thermal
        val statusText = when (snap.thermalStatus) {
            0 -> "Kein Throttling"
            1 -> "Leicht erhöht"
            2 -> "Moderat"
            3 -> "Stark (Throttling)"
            else -> "Kritisch (${snap.thermalStatus})"
        }
        thermalStatusView.text = statusText
        thermalStatusView.setTextColor(
            when {
                snap.thermalStatus >= 3 -> CoreTheme.DANGER
                snap.thermalStatus >= 1 -> CoreTheme.WARN
                else -> CoreTheme.ACCENT
            }
        )
        renderThermals(snap.thermals)

        // Akku & Speicher
        val bat = snap.battery
        val batColor = when {
            bat.levelPercent <= 15 -> CoreTheme.DANGER
            bat.isCharging -> CoreTheme.ACCENT
            else -> CoreTheme.CYAN
        }
        batteryHeadlineView.text = "${bat.levelPercent} % · ${bat.plugLabel}"
        batteryHeadlineView.setTextColor(batColor)
        batteryMeter.setProgress(bat.levelPercent.toFloat(), batColor)
        batterySubView.text = buildString {
            append(String.format("%.2f W · %.0f mA · %.2f V · %.1f °C", bat.powerWatts, bat.currentMa, bat.voltageMv / 1000f, bat.tempC))
            if (bat.chargeCounterMah > 0) append(" · ${bat.chargeCounterMah} mAh")
        }

        val st = snap.storage
        storageHeadlineView.text = "${Formatters.formatBytes(st.usedBytes)} / ${Formatters.formatBytes(st.totalBytes)} (${String.format("%.0f", st.usedPercent)}%)"
        storageMeter.setProgress(st.usedPercent, CoreTheme.loadColor(st.usedPercent))
    }

    private fun renderCores(cores: List<CpuCoreInfo>) {
        if (cores.isEmpty()) return
        if (coreRowViews.size != cores.size) {
            coresContainer.removeAllViews()
            coreRowViews.clear()
            var i = 0
            while (i < cores.size) {
                val row = CoreTheme.row(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = CoreTheme.dp(ctx, 6) }
                }
                for (col in 0..1) {
                    val idx = i + col
                    if (idx < cores.size) {
                        val tileBox = LinearLayout(ctx).apply {
                            orientation = LinearLayout.VERTICAL
                            background = CoreTheme.roundedBg(ctx, CoreTheme.SURFACE_ELEVATED, radiusDp = 10)
                            val p = CoreTheme.dp(ctx, 8)
                            setPadding(p, p, p, p)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (col == 0) rightMargin = CoreTheme.dp(ctx, 4) else leftMargin = CoreTheme.dp(ctx, 4)
                            }
                        }
                        val top = CoreTheme.row(ctx)
                        val title = CoreTheme.label(ctx, "CPU $idx", sizeSp = 11f, color = CoreTheme.TEXT_SECONDARY, bold = true)
                            .apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                        val pct = CoreTheme.label(ctx, "0%", sizeSp = 11f, color = CoreTheme.ACCENT, bold = true, mono = true)
                        top.addView(title)
                        top.addView(pct)

                        val freq = CoreTheme.label(ctx, "--", sizeSp = 11.5f, color = CoreTheme.TEXT_PRIMARY, mono = true)
                        val meter = HorizontalMeterView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, CoreTheme.dp(ctx, 4)).apply {
                                topMargin = CoreTheme.dp(ctx, 4)
                            }
                        }
                        tileBox.addView(top)
                        tileBox.addView(freq)
                        tileBox.addView(meter)
                        row.addView(tileBox)
                        coreRowViews.add(CoreTile(title, freq, pct, meter))
                    } else {
                        row.addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        })
                    }
                }
                coresContainer.addView(row)
                i += 2
            }
        }

        cores.forEachIndexed { idx, c ->
            val tile = coreRowViews.getOrNull(idx) ?: return@forEachIndexed
            val maxStr = if (c.maxKHz > 0) " / ${Formatters.formatFreqKHz(c.maxKHz)}" else ""
            tile.freq.text = "${Formatters.formatFreqKHz(c.curKHz)}$maxStr"
            tile.pct.text = String.format("%.0f%%", c.usagePercent)
            val col = CoreTheme.loadColor(c.usagePercent)
            tile.pct.setTextColor(col)
            tile.meter.setProgress(c.usagePercent, col)
        }
    }

    private fun renderThermals(sensors: List<ThermalSensor>) {
        thermalGrid.removeAllViews()
        if (sensors.isEmpty()) {
            thermalGrid.addView(CoreTheme.label(ctx, "Mit ADB verbinden für alle 8 Thermal-HAL-Sensoren.", sizeSp = 12f, color = CoreTheme.TEXT_MUTED))
            return
        }
        var i = 0
        while (i < sensors.size) {
            val row = CoreTheme.row(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = CoreTheme.dp(ctx, 6) }
            }
            for (col in 0..1) {
                val s = sensors.getOrNull(i + col)
                if (s != null) {
                    val color = CoreTheme.tempColor(s.tempC, s.throttlingLimitC)
                    val box = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        background = CoreTheme.roundedBg(ctx, CoreTheme.SURFACE_ELEVATED, radiusDp = 10)
                        val p = CoreTheme.dp(ctx, 9)
                        setPadding(p, p, p, p)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (col == 0) rightMargin = CoreTheme.dp(ctx, 4) else leftMargin = CoreTheme.dp(ctx, 4)
                        }
                    }
                    val top = CoreTheme.row(ctx, Gravity.CENTER_VERTICAL)
                    val nameLbl = CoreTheme.label(ctx, s.name.replace("POWER_AMPLIFIER", "PA"), sizeSp = 11f, color = CoreTheme.TEXT_SECONDARY, bold = true)
                        .apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
                    val valLbl = CoreTheme.label(ctx, String.format("%.1f °C", s.tempC), sizeSp = 14f, color = color, bold = true, mono = true)
                    top.addView(nameLbl)
                    top.addView(valLbl)
                    box.addView(top)
                    if (s.throttlingLimitC != null) {
                        box.addView(CoreTheme.label(ctx, "Limit ${String.format("%.0f", s.throttlingLimitC)} °C", sizeSp = 10f, color = CoreTheme.TEXT_MUTED, mono = true))
                    }
                    row.addView(box)
                } else {
                    row.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                }
            }
            thermalGrid.addView(row)
            i += 2
        }
    }
}
