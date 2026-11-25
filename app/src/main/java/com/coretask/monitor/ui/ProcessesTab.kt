package com.coretask.monitor.ui

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.coretask.monitor.data.Formatters
import com.coretask.monitor.data.LocalTelemetry
import com.coretask.monitor.data.ProcessDetail
import com.coretask.monitor.data.ProcessInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Prozess- & App-Manager mit Echtzeit-PSS/RSS/CPU-%, Suchfilter, System-Schutz
 * und Aktionen (Force-Stop, Hintergrund-Drosselung, Einfrieren, Deep-Memory-Inspektor).
 */
class ProcessesTab(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val local: LocalTelemetry,
    private val isAdbConnected: () -> Boolean,
    private val onRefreshRequest: () -> Unit,
    private val onInspectDetail: suspend (Int, String) -> ProcessDetail?,
    private val onForceStop: suspend (String) -> Result<String>,
    private val onRestrictBg: suspend (String, Boolean) -> Result<String>,
    private val onSetDisabled: suspend (String, Boolean) -> Result<String>
) {
    enum class FilterMode { ALL, USER, SYSTEM }
    enum class SortMode { RAM, CPU }

    val rootView: LinearLayout
    private val summaryView: TextView
    private val listView: ListView
    private val filterButtons = mutableMapOf<FilterMode, TextView>()
    private val sortButton: TextView

    private var allProcesses: List<ProcessInfo> = emptyList()
    private var filtered: List<ProcessInfo> = emptyList()
    private var searchQuery: String = ""
    private var filterMode: FilterMode = FilterMode.ALL
    private var sortMode: SortMode = SortMode.RAM

    private val adapter = ProcessAdapter()

    init {
        rootView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CoreTheme.BG)
            val p = CoreTheme.dp(ctx, 14)
            setPadding(p, CoreTheme.dp(ctx, 8), p, 0)
        }

        // Suchleiste + Refresh
        val searchRow = CoreTheme.row(ctx)
        val searchInput = CoreTheme.darkInput(ctx, "Prozess oder App suchen…", InputType.TYPE_CLASS_TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString().orEmpty().trim().lowercase()
                    applyFilters()
                }
            })
        }
        val refreshBtn = CoreTheme.actionButton(ctx, "Aktual.", CoreTheme.SURFACE_ELEVATED, CoreTheme.ACCENT) {
            onRefreshRequest()
        }
        searchRow.addView(searchInput)
        searchRow.addView(refreshBtn)
        rootView.addView(searchRow)
        rootView.addView(CoreTheme.spacer(ctx, 8))

        // Filter-Pills + Sortierung
        val controlsRow = CoreTheme.row(ctx)
        listOf(
            FilterMode.ALL to "Alle",
            FilterMode.USER to "Apps",
            FilterMode.SYSTEM to "System"
        ).forEach { (mode, title) ->
            val pill = CoreTheme.pillBadge(ctx, title, CoreTheme.TEXT_SECONDARY).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = CoreTheme.dp(ctx, 6)
                }
                setOnClickListener {
                    filterMode = mode
                    updateFilterPills()
                    applyFilters()
                }
            }
            filterButtons[mode] = pill
            controlsRow.addView(pill)
        }
        controlsRow.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        sortButton = CoreTheme.pillBadge(ctx, "Sort: RAM", CoreTheme.CYAN).apply {
            setOnClickListener {
                sortMode = if (sortMode == SortMode.RAM) SortMode.CPU else SortMode.RAM
                text = if (sortMode == SortMode.RAM) "Sort: RAM" else "Sort: CPU"
                applyFilters()
            }
        }
        controlsRow.addView(sortButton)
        rootView.addView(controlsRow)
        rootView.addView(CoreTheme.spacer(ctx, 6))

        summaryView = CoreTheme.label(ctx, "Lade Prozesse…", sizeSp = 11.5f, color = CoreTheme.TEXT_MUTED, mono = true)
        rootView.addView(summaryView)
        rootView.addView(CoreTheme.spacer(ctx, 6))

        listView = ListView(ctx).apply {
            divider = null
            dividerHeight = CoreTheme.dp(ctx, 6)
            setSelector(android.R.color.transparent)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@ProcessesTab.adapter
            setOnItemClickListener { _, _, position, _ ->
                filtered.getOrNull(position)?.let { showProcessDialog(it) }
            }
        }
        rootView.addView(listView)
        updateFilterPills()
    }

    fun update(processes: List<ProcessInfo>, adbActive: Boolean) {
        allProcesses = processes
        applyFilters()
        val modeNote = if (adbActive) "Live via ADB (PSS/RSS/CPU)" else "Basis-Modus (nur installierte Apps)"
        summaryView.text = "${filtered.size} von ${allProcesses.size} · $modeNote"
    }

    private fun updateFilterPills() {
        filterButtons.forEach { (mode, tv) ->
            val active = mode == filterMode
            val col = if (active) CoreTheme.ACCENT else CoreTheme.TEXT_MUTED
            tv.setTextColor(col)
            tv.background = CoreTheme.roundedBg(
                ctx,
                if (active) Color.argb(40, 0, 229, 160) else CoreTheme.SURFACE,
                radiusDp = 20,
                strokeColor = if (active) CoreTheme.ACCENT else CoreTheme.BORDER
            )
        }
    }

    private fun applyFilters() {
        var list = allProcesses.filter { p ->
            when (filterMode) {
                FilterMode.ALL -> true
                FilterMode.USER -> p.isUserApp
                FilterMode.SYSTEM -> p.isSystemApp || p.isProtected
            }
        }
        if (searchQuery.isNotEmpty()) {
            list = list.filter {
                it.label.lowercase().contains(searchQuery) ||
                    it.processName.lowercase().contains(searchQuery) ||
                    it.pid.toString() == searchQuery
            }
        }
        filtered = when (sortMode) {
            SortMode.RAM -> list.sortedByDescending { if (it.pssKb > 0) it.pssKb else it.rssKb }
            SortMode.CPU -> list.sortedWith(compareByDescending<ProcessInfo> { it.cpuPercent }.thenByDescending { it.pssKb })
        }
        adapter.notifyDataSetChanged()
        val modeNote = if (isAdbConnected()) "Live via ADB" else "Basis-Modus"
        summaryView.text = "${filtered.size} von ${allProcesses.size} · $modeNote"
    }

    private fun showProcessDialog(proc: ProcessInfo) {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(CoreTheme.SURFACE)
            val p = CoreTheme.dp(ctx, 18)
            setPadding(p, p, p, p)
        }

        box.addView(CoreTheme.label(ctx, proc.label, sizeSp = 17f, bold = true))
        box.addView(CoreTheme.label(ctx, "${proc.processName}  (PID ${proc.pid})", sizeSp = 11.5f, color = CoreTheme.TEXT_SECONDARY, mono = true))
        if (proc.isProtected) {
            box.addView(CoreTheme.spacer(ctx, 6))
            box.addView(CoreTheme.label(ctx, "Systemkritischer Kernprozess — geschützt gegen versehentliches Einfrieren.", sizeSp = 11.5f, color = CoreTheme.WARN))
        }

        box.addView(CoreTheme.spacer(ctx, 10))
        val detailView = CoreTheme.label(
            ctx,
            if (isAdbConnected() && proc.pid > 0) "Lade detaillierte RAM-Aufschlüsselung (PSS/Grafik/ZRAM)…"
            else "Für Live-RAM-Aufschlüsselung & Force-Stop im Tab „ADB“ verbinden.",
            sizeSp = 12f,
            color = CoreTheme.CYAN,
            mono = true
        )
        box.addView(detailView)
        box.addView(CoreTheme.spacer(ctx, 14))

        val dialog = AlertDialog.Builder(ctx, android.R.style.Theme_Material_Dialog_Alert)
            .setView(box)
            .create()

        if (isAdbConnected() && proc.packageName.contains('.')) {
            val stopLabel = if (proc.isProtected) "Force-Stop erzwingen (Achtung: System!)" else "Beenden erzwingen (Force-Stop)"
            box.addView(CoreTheme.actionButton(ctx, stopLabel, Color.parseColor("#3B1220"), CoreTheme.DANGER, CoreTheme.DANGER) {
                scope.launch {
                    val res = onForceStop(proc.packageName)
                    Toast.makeText(ctx, res.getOrElse { it.message ?: "Fehler" }, Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onRefreshRequest()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = CoreTheme.dp(ctx, 8)
                }
            })

            if (!proc.isProtected) {
                box.addView(CoreTheme.actionButton(ctx, "Hintergrund einschränken (Standby: Restricted)", CoreTheme.SURFACE_ELEVATED, CoreTheme.WARN, CoreTheme.WARN) {
                    scope.launch {
                        val res = onRestrictBg(proc.packageName, true)
                        Toast.makeText(ctx, res.getOrElse { it.message ?: "Fehler" }, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = CoreTheme.dp(ctx, 8)
                    }
                })

                val freezeTitle = if (proc.isDisabled) "App wieder aktivieren (pm enable)" else "App einfrieren (pm disable-user)"
                box.addView(CoreTheme.actionButton(ctx, freezeTitle, CoreTheme.SURFACE_ELEVATED, CoreTheme.PURPLE, CoreTheme.PURPLE) {
                    scope.launch {
                        val res = onSetDisabled(proc.packageName, !proc.isDisabled)
                        Toast.makeText(ctx, res.getOrElse { it.message ?: "Fehler" }, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        onRefreshRequest()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = CoreTheme.dp(ctx, 8)
                    }
                })
            }
        }

        if (proc.packageName.contains('.')) {
            box.addView(CoreTheme.actionButton(ctx, "Android App-Info öffnen", CoreTheme.SURFACE_ELEVATED, CoreTheme.TEXT_PRIMARY) {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${proc.packageName}")
                    })
                }
                dialog.dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
        }

        dialog.show()

        if (isAdbConnected() && proc.pid > 0) {
            scope.launch {
                val d = onInspectDetail(proc.pid, proc.processName)
                if (d != null && dialog.isShowing) {
                    detailView.text = buildString {
                        appendLine("TOTAL PSS:  ${Formatters.formatKb(d.totalPssKb)}  (echter Anteil)")
                        appendLine("TOTAL RSS:  ${Formatters.formatKb(d.totalRssKb)}  (inkl. Shared)")
                        appendLine("ZRAM Swap:  ${Formatters.formatKb(d.totalSwapPssKb)}")
                        appendLine("Grafik GPU: ${Formatters.formatKb(d.graphicsKb)}")
                        appendLine("Native/Java:${Formatters.formatKb(d.nativeHeapKb)} / ${Formatters.formatKb(d.javaHeapKb)}")
                        append("Views: ${d.viewsCount} · Activities: ${d.activitiesCount}")
                    }
                }
            }
        }
    }

    private inner class ProcessAdapter : BaseAdapter() {
        override fun getCount(): Int = filtered.size
        override fun getItem(position: Int): ProcessInfo = filtered[position]
        override fun getItemId(position: Int): Long = filtered[position].let { (it.pid.toLong() shl 32) xor it.processName.hashCode().toLong() }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val holder: Holder
            val rowView: LinearLayout
            if (convertView == null) {
                rowView = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = CoreTheme.roundedBg(ctx, CoreTheme.SURFACE, radiusDp = 12, strokeColor = CoreTheme.BORDER)
                    val p = CoreTheme.dp(ctx, 11)
                    setPadding(p, p, p, p)
                }
                val icon = ImageView(ctx).apply {
                    val sz = CoreTheme.dp(ctx, 36)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { rightMargin = CoreTheme.dp(ctx, 10) }
                }
                val mid = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val titleRow = CoreTheme.row(ctx)
                val title = CoreTheme.label(ctx, "", sizeSp = 13.5f, bold = true).apply {
                    isSingleLine = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val tag = CoreTheme.label(ctx, "", sizeSp = 9.5f, color = CoreTheme.WARN, bold = true).apply {
                    setPadding(CoreTheme.dp(ctx, 5), 0, 0, 0)
                }
                titleRow.addView(title)
                titleRow.addView(tag)
                val sub = CoreTheme.label(ctx, "", sizeSp = 11f, color = CoreTheme.TEXT_MUTED, mono = true).apply {
                    isSingleLine = true
                }
                mid.addView(titleRow)
                mid.addView(sub)

                val right = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    setPadding(CoreTheme.dp(ctx, 8), 0, 0, 0)
                }
                val mem = CoreTheme.label(ctx, "", sizeSp = 13f, color = CoreTheme.CYAN, bold = true, mono = true)
                val cpu = CoreTheme.label(ctx, "", sizeSp = 11f, color = CoreTheme.TEXT_SECONDARY, mono = true)
                right.addView(mem)
                right.addView(cpu)

                rowView.addView(icon)
                rowView.addView(mid)
                rowView.addView(right)

                holder = Holder(icon, title, tag, sub, mem, cpu)
                rowView.tag = holder
            } else {
                rowView = convertView as LinearLayout
                holder = rowView.tag as Holder
            }

            val item = filtered[position]
            val drawable = local.getAppIcon(item.packageName)
            if (drawable != null) {
                holder.icon.setImageDrawable(drawable)
                holder.icon.visibility = View.VISIBLE
            } else {
                holder.icon.setImageResource(android.R.drawable.sym_def_app_icon)
            }

            holder.title.text = item.label
            holder.tag.text = when {
                item.isDisabled -> "EINGEFROREN"
                item.isProtected -> "GESCHÜTZT"
                else -> ""
            }
            holder.tag.setTextColor(if (item.isDisabled) CoreTheme.PURPLE else CoreTheme.WARN)
            holder.sub.text = if (item.pid > 0) "PID ${item.pid} · ${item.processName}" else item.packageName

            if (item.pssKb > 0 || item.rssKb > 0) {
                val primaryKb = if (item.pssKb > 0) item.pssKb else item.rssKb
                val prefix = if (item.pssKb > 0) "PSS " else "RSS "
                holder.mem.text = "$prefix${Formatters.formatKb(primaryKb)}"
                holder.cpu.text = if (item.cpuPercent > 0.05f) String.format("CPU %.1f%%", item.cpuPercent) else "RSS ${Formatters.formatKb(item.rssKb)}"
                holder.cpu.setTextColor(if (item.cpuPercent >= 15f) CoreTheme.WARN else CoreTheme.TEXT_MUTED)
            } else {
                holder.mem.text = if (item.isDisabled) "Aus" else "Installiert"
                holder.cpu.text = "ADB nötig"
                holder.cpu.setTextColor(CoreTheme.TEXT_MUTED)
            }
            return rowView
        }
    }

    private data class Holder(
        val icon: ImageView,
        val title: TextView,
        val tag: TextView,
        val sub: TextView,
        val mem: TextView,
        val cpu: TextView
    )
}
