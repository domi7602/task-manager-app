package com.coretask.monitor.ui

import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.coretask.monitor.data.ServiceInfo
import com.coretask.monitor.data.WakeLockInfo

/**
 * Inspektor für laufende Hintergrund-Services und aktive WakeLocks / Suspend Blockers.
 */
class ServicesTab(
    private val ctx: Context,
    private val onRefreshRequest: () -> Unit
) {
    val rootView: LinearLayout

    private val srvPill: TextView
    private val wakePill: TextView
    private val infoLine: TextView
    private val listView: ListView

    private var showWakeLocks = false
    private var services: List<ServiceInfo> = emptyList()
    private var wakeLocks: List<WakeLockInfo> = emptyList()
    private val adapter = ItemAdapter()

    init {
        rootView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CoreTheme.BG)
            val p = CoreTheme.dp(ctx, 14)
            setPadding(p, CoreTheme.dp(ctx, 8), p, 0)
        }

        val topRow = CoreTheme.row(ctx)
        srvPill = CoreTheme.pillBadge(ctx, "Services (0)", CoreTheme.ACCENT).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
            setOnClickListener {
                showWakeLocks = false
                updatePills()
                adapter.notifyDataSetChanged()
            }
        }
        wakePill = CoreTheme.pillBadge(ctx, "WakeLocks (0)", CoreTheme.TEXT_MUTED).apply {
            setOnClickListener {
                showWakeLocks = true
                updatePills()
                adapter.notifyDataSetChanged()
            }
        }
        val spacer = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
        val refreshBtn = CoreTheme.actionButton(ctx, "Aktual.", CoreTheme.SURFACE_ELEVATED, CoreTheme.ACCENT) {
            onRefreshRequest()
        }
        topRow.addView(srvPill)
        topRow.addView(wakePill)
        topRow.addView(spacer)
        topRow.addView(refreshBtn)
        rootView.addView(topRow)
        rootView.addView(CoreTheme.spacer(ctx, 8))

        infoLine = CoreTheme.label(ctx, "Verbinde im Tab „ADB“, um laufende Services & WakeLocks auszulesen.", sizeSp = 12f, color = CoreTheme.TEXT_SECONDARY)
        rootView.addView(infoLine)
        rootView.addView(CoreTheme.spacer(ctx, 8))

        listView = ListView(ctx).apply {
            divider = null
            dividerHeight = CoreTheme.dp(ctx, 6)
            setSelector(android.R.color.transparent)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@ServicesTab.adapter
        }
        rootView.addView(listView)
        updatePills()
    }

    fun update(srvList: List<ServiceInfo>, wlList: List<WakeLockInfo>, adbConnected: Boolean) {
        services = srvList
        wakeLocks = wlList
        srvPill.text = "Services (${services.size})"
        wakePill.text = "WakeLocks (${wakeLocks.size})"
        infoLine.text = if (adbConnected) {
            "${services.size} laufende Hintergrund-Services · ${wakeLocks.count { !it.isSuspendBlocker }} WakeLocks · ${wakeLocks.count { it.isSuspendBlocker }} Suspend Blockers"
        } else {
            "Verbinde im Tab „ADB“, um laufende Services & WakeLocks auszulesen."
        }
        adapter.notifyDataSetChanged()
    }

    private fun updatePills() {
        val srvColor = if (!showWakeLocks) CoreTheme.ACCENT else CoreTheme.TEXT_MUTED
        val wlColor = if (showWakeLocks) CoreTheme.PURPLE else CoreTheme.TEXT_MUTED
        srvPill.setTextColor(srvColor)
        srvPill.background = CoreTheme.roundedBg(ctx, if (!showWakeLocks) Color.argb(40, 0, 229, 160) else CoreTheme.SURFACE, 20, if (!showWakeLocks) CoreTheme.ACCENT else CoreTheme.BORDER)
        wakePill.setTextColor(wlColor)
        wakePill.background = CoreTheme.roundedBg(ctx, if (showWakeLocks) Color.argb(40, 167, 139, 250) else CoreTheme.SURFACE, 20, if (showWakeLocks) CoreTheme.PURPLE else CoreTheme.BORDER)
    }

    private inner class ItemAdapter : BaseAdapter() {
        override fun getCount(): Int = if (showWakeLocks) wakeLocks.size else services.size
        override fun getItem(position: Int): Any = if (showWakeLocks) wakeLocks[position] else services[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val box = (convertView as? LinearLayout) ?: LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = CoreTheme.roundedBg(ctx, CoreTheme.SURFACE, radiusDp = 12, strokeColor = CoreTheme.BORDER)
                val p = CoreTheme.dp(ctx, 11)
                setPadding(p, p, p, p)
                addView(CoreTheme.label(ctx, "", sizeSp = 13f, bold = true))
                addView(CoreTheme.label(ctx, "", sizeSp = 11f, color = CoreTheme.TEXT_SECONDARY, mono = true))
            }
            val t1 = box.getChildAt(0) as TextView
            val t2 = box.getChildAt(1) as TextView
            if (showWakeLocks) {
                val w = wakeLocks[position]
                t1.text = w.name
                t1.setTextColor(if (w.isSuspendBlocker) CoreTheme.CYAN else CoreTheme.WARN)
                t2.text = w.detail
            } else {
                val s = services[position]
                t1.text = s.packageName
                t1.setTextColor(CoreTheme.TEXT_PRIMARY)
                val clientPart = if (s.clientPackage.isNotEmpty()) " · Client: ${s.clientPackage}" else ""
                t2.text = "${s.componentShort} (PID ${s.pid})$clientPart"
            }
            return box
        }
    }
}
