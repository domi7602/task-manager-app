package com.coretask.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Lokale Telemetrie komplett ohne ADB und ohne Root (Basis-Modus).
 * Liefert RAM, Akku/Strom/Watt/Temperatur, Speicher, Thermal-Status und App-Metadaten/Icons.
 */
class LocalTelemetry(private val context: Context) {

    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val pm = context.packageManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val labelCache = ConcurrentHashMap<String, String>()
    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val appFlagsCache = ConcurrentHashMap<String, Int>()

    val deviceTitle: String = "${Build.MANUFACTURER.uppercase()} ${Build.MODEL}"
    val osSummary: String = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

    fun readDashboardSnapshot(): DashboardSnapshot {
        return DashboardSnapshot(
            adbMode = false,
            deviceTitle = deviceTitle,
            osSummary = osSummary,
            cpu = readLocalCpu(),
            ram = readLocalRam(),
            battery = readBattery(),
            storage = readStorage(),
            thermals = readLocalThermalFallback(),
            thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                powerManager.currentThermalStatus
            } else 0,
            thermalHeadroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { powerManager.getThermalHeadroom(10) }.getOrNull()?.takeIf { !it.isNaN() }
            } else null
        )
    }

    fun readBattery(): BatteryState {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else 0
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val plugLabel = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "Netzteil (AC)"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Kabellos"
            else -> if (isCharging) "Lädt" else "Entlädt"
        }
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tech = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY) ?: ""

        // CURRENT_NOW ist auf Android meist in µA (manche Geräte in mA)
        val rawCurrent = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        val currentMa = if (rawCurrent == Int.MIN_VALUE) {
            0f
        } else if (kotlin.math.abs(rawCurrent) > 10_000) {
            rawCurrent / 1000f
        } else {
            rawCurrent.toFloat()
        }
        val powerWatts = kotlin.math.abs((voltageMv / 1000f) * (currentMa / 1000f))

        val rawCharge = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val chargeMah = if (rawCharge > 0) rawCharge / 1000 else 0

        return BatteryState(
            levelPercent = pct,
            isCharging = isCharging,
            plugLabel = plugLabel,
            voltageMv = voltageMv,
            currentMa = currentMa,
            powerWatts = powerWatts,
            tempC = tempTenths / 10f,
            chargeCounterMah = chargeMah,
            technology = tech
        )
    }

    fun readLocalRam(): RamState {
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return RamState(
            totalKb = mi.totalMem / 1024L,
            availableKb = mi.availMem / 1024L,
            freeKb = 0L,
            cachedKb = 0L,
            swapTotalKb = 0L,
            swapFreeKb = 0L
        )
    }

    fun readStorage(): StorageState {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.totalBytes
        val free = stat.availableBytes
        return StorageState(
            totalBytes = total,
            usedBytes = (total - free).coerceAtLeast(0L),
            freeBytes = free
        )
    }

    private fun readLocalCpu(): CpuState {
        val count = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cores = (0 until count).map { i ->
            val cur = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq")
            val max = readLongFile("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            val pct = if (cur > 0 && max > 0) (cur * 100f / max).coerceIn(0f, 100f) else 0f
            CpuCoreInfo(i, cur, max, pct)
        }
        val upSec = SystemClock.elapsedRealtime() / 1000L
        val h = upSec / 3600
        val m = (upSec % 3600) / 60
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else Build.HARDWARE
        return CpuState(
            totalUsagePercent = 0f,
            cores = cores,
            loadAverage = "ADB nötig",
            uptimeText = "${h}h ${m}m",
            socName = soc
        )
    }

    private fun readLocalThermalFallback(): List<ThermalSensor> {
        val bat = readBattery()
        return if (bat.tempC > 0f) {
            listOf(ThermalSensor("BATTERY", bat.tempC, 50f, 0))
        } else emptyList()
    }

    /**
     * Fallback-Liste aller installierten Benutzer-Apps, falls ADB noch nicht gekoppelt ist.
     */
    fun readInstalledAppsFallback(): List<ProcessInfo> {
        val apps = runCatching {
            pm.getInstalledApplications(PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())

        return apps.mapNotNull { info ->
            val pkg = info.packageName
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSys = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isUser = !isSystem || isUpdatedSys
            if (!isUser && pkg != "com.mi.android.globallauncher") return@mapNotNull null
            val label = getAppLabel(pkg)
            ProcessInfo(
                pid = 0,
                processName = pkg,
                packageName = pkg,
                label = label,
                pssKb = 0L,
                rssKb = 0L,
                isProtected = isProtectedProcess(pkg),
                isSystemApp = isSystem,
                isUserApp = isUser,
                isDisabled = !info.enabled
            )
        }.sortedBy { it.label.lowercase() }
    }

    fun getAppLabel(packageName: String): String {
        val basePkg = packageName.substringBefore(':')
        return labelCache.getOrPut(basePkg) {
            runCatching {
                val ai = pm.getApplicationInfo(basePkg, 0)
                appFlagsCache[basePkg] = ai.flags
                pm.getApplicationLabel(ai).toString()
            }.getOrElse {
                when (basePkg) {
                    "system" -> "Android System"
                    "surfaceflinger" -> "SurfaceFlinger (Display)"
                    "zygote64", "zygote" -> "Android Zygote"
                    else -> basePkg.substringAfterLast('.')
                }
            }
        }
    }

    fun getAppIcon(packageName: String): Drawable? {
        val basePkg = packageName.substringBefore(':')
        iconCache[basePkg]?.let { return it }
        val loaded = runCatching { pm.getApplicationIcon(basePkg) }.getOrNull()
        if (loaded != null) iconCache[basePkg] = loaded
        return loaded
    }

    fun isSystemApp(packageName: String): Boolean {
        val basePkg = packageName.substringBefore(':')
        val flags = appFlagsCache[basePkg] ?: runCatching {
            pm.getApplicationInfo(basePkg, 0).flags.also { appFlagsCache[basePkg] = it }
        }.getOrElse { return true }
        return (flags and ApplicationInfo.FLAG_SYSTEM) != 0
    }

    fun isAppDisabled(packageName: String): Boolean {
        val basePkg = packageName.substringBefore(':')
        return runCatching { !pm.getApplicationInfo(basePkg, 0).enabled }.getOrDefault(false)
    }

    private fun readLongFile(path: String): Long =
        runCatching { File(path).readText().trim().toLong() }.getOrDefault(0L)

    companion object {
        private val PROTECTED_EXACT = setOf(
            "system",
            "system_server",
            "surfaceflinger",
            "zygote",
            "zygote64",
            "webview_zygote",
            "com.android.systemui",
            "com.android.phone",
            "com.android.networkstack.process",
            "com.android.settings",
            "com.mi.android.globallauncher",
            "com.miui.home",
            "com.android.inputmethod.latin",
            "com.google.android.inputmethod.latin",
            "com.coretask.monitor"
        )

        fun isProtectedProcess(processOrPkg: String): Boolean {
            val base = processOrPkg.substringBefore(':')
            if (base in PROTECTED_EXACT) return true
            if (!base.contains('.')) return true // Native System-Daemons ohne Paketnamen
            if (base.startsWith("android.") || base.startsWith("com.android.providers.")) return true
            return false
        }
    }
}
