package com.coretask.monitor.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Persistente Merkliste für einzeln deaktivierte Service-Komponenten,
 * damit jede abgeschaltete Komponente im Dienste-Tab jederzeit wieder aktiviert werden kann.
 */
class DisabledComponentsStore(context: Context) {

    private val prefs = context.getSharedPreferences("coretask_disabled_components", Context.MODE_PRIVATE)
    private val _entries = MutableStateFlow(loadAll())
    val entries: StateFlow<List<DisabledComponentEntry>> = _entries

    @Synchronized
    fun recordDisabled(packageName: String, componentShort: String, appLabel: String) {
        val current = loadAll().filterNot { it.packageName == packageName && it.componentShort == componentShort }.toMutableList()
        current.add(0, DisabledComponentEntry(packageName, componentShort, appLabel, System.currentTimeMillis()))
        saveAll(current)
        _entries.value = current
    }

    @Synchronized
    fun removeEnabled(packageName: String, componentShort: String) {
        val updated = loadAll().filterNot { it.packageName == packageName && it.componentShort == componentShort }
        saveAll(updated)
        _entries.value = updated
    }

    private fun loadAll(): List<DisabledComponentEntry> {
        val raw = prefs.getString(KEY_LIST, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 4) return@mapNotNull null
            val pkg = parts[0].trim()
            val comp = parts[1].trim()
            val ts = parts[2].toLongOrNull() ?: 0L
            val label = parts.subList(3, parts.size).joinToString("|").ifBlank { pkg }
            if (pkg.isEmpty() || comp.isEmpty()) null
            else DisabledComponentEntry(pkg, comp, label, ts)
        }.sortedByDescending { it.disabledAtMs }.toList()
    }

    private fun saveAll(list: List<DisabledComponentEntry>) {
        val serialized = list.joinToString("\n") { e ->
            val safeLabel = e.appLabel.replace("\n", " ").replace("|", "/")
            "${e.packageName}|${e.componentShort}|${e.disabledAtMs}|$safeLabel"
        }
        prefs.edit().putString(KEY_LIST, serialized).apply()
    }

    companion object {
        private const val KEY_LIST = "entries_v1"
    }
}
