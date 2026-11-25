package com.coretask.monitor.data

/**
 * Datenmodelle für Dashboard, Prozess-Manager, Dienste & System-Telemetrie.
 */

data class CpuCoreInfo(
    val id: Int,
    val curKHz: Long,
    val maxKHz: Long,
    val usagePercent: Float
)

data class CpuState(
    val totalUsagePercent: Float = 0f,
    val cores: List<CpuCoreInfo> = emptyList(),
    val loadAverage: String = "--",
    val uptimeText: String = "--",
    val socName: String = ""
)

data class RamState(
    val totalKb: Long = 0L,
    val availableKb: Long = 0L,
    val freeKb: Long = 0L,
    val cachedKb: Long = 0L,
    val swapTotalKb: Long = 0L,
    val swapFreeKb: Long = 0L
) {
    val usedKb: Long get() = (totalKb - availableKb).coerceAtLeast(0L)
    val usedPercent: Float get() = if (totalKb > 0) (usedKb * 100f / totalKb) else 0f
    val swapUsedKb: Long get() = (swapTotalKb - swapFreeKb).coerceAtLeast(0L)
    val swapUsedPercent: Float get() = if (swapTotalKb > 0) (swapUsedKb * 100f / swapTotalKb) else 0f
}

data class ThermalSensor(
    val name: String,
    val tempC: Float,
    val throttlingLimitC: Float? = null,
    val status: Int = 0
)

data class BatteryState(
    val levelPercent: Int = 0,
    val isCharging: Boolean = false,
    val plugLabel: String = "Akku",
    val voltageMv: Int = 0,
    val currentMa: Float = 0f,
    val powerWatts: Float = 0f,
    val tempC: Float = 0f,
    val chargeCounterMah: Int = 0,
    val technology: String = ""
)

data class StorageState(
    val totalBytes: Long = 0L,
    val usedBytes: Long = 0L,
    val freeBytes: Long = 0L
) {
    val usedPercent: Float get() = if (totalBytes > 0) (usedBytes * 100f / totalBytes) else 0f
}

data class ProcessInfo(
    val pid: Int,
    val processName: String,
    val packageName: String,
    val label: String,
    val pssKb: Long,
    val rssKb: Long,
    val swapKb: Long = 0L,
    val cpuPercent: Float = 0f,
    val isProtected: Boolean = false,
    val isSystemApp: Boolean = false,
    val isUserApp: Boolean = false,
    val isDisabled: Boolean = false
)

data class ProcessDetail(
    val pid: Int,
    val processName: String,
    val javaHeapKb: Long,
    val nativeHeapKb: Long,
    val codeKb: Long,
    val graphicsKb: Long,
    val privateOtherKb: Long,
    val totalPssKb: Long,
    val totalRssKb: Long,
    val totalSwapPssKb: Long,
    val viewsCount: Int,
    val activitiesCount: Int
)

data class ServiceInfo(
    val packageName: String,
    val componentShort: String,
    val pid: Int,
    val clientPackage: String
)

data class WakeLockInfo(
    val name: String,
    val detail: String,
    val isSuspendBlocker: Boolean
)

data class DashboardSnapshot(
    val adbMode: Boolean = false,
    val deviceTitle: String = "",
    val osSummary: String = "",
    val cpu: CpuState = CpuState(),
    val ram: RamState = RamState(),
    val battery: BatteryState = BatteryState(),
    val storage: StorageState = StorageState(),
    val thermals: List<ThermalSensor> = emptyList(),
    val thermalStatus: Int = 0,
    val thermalHeadroom: Float? = null,
    val runningServiceCount: Int? = null
)

object Formatters {
    fun formatKb(kb: Long): String {
        val abs = kotlin.math.abs(kb)
        return when {
            abs >= 1024L * 1024L -> String.format("%.2f GB", kb / (1024.0 * 1024.0))
            abs >= 1024L -> String.format("%.1f MB", kb / 1024.0)
            else -> "$kb KB"
        }
    }

    fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) String.format("%.1f GB", gb)
        else String.format("%.0f MB", bytes / (1024.0 * 1024.0))
    }

    fun formatFreqKHz(khz: Long): String = when {
        khz <= 0L -> "--"
        khz >= 1_000_000L -> String.format("%.2f GHz", khz / 1_000_000.0)
        else -> "${khz / 1000} MHz"
    }
}
