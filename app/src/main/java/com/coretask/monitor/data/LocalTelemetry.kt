package com.coretask.monitor.data

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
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
 * Liefert RAM, Akku/Strom/Watt/Temperatur, Speicher, Live-Netzwerk-Speed,
 * Thermal-Status, deaktivierte Apps und App-Metadaten/Icons.
 */
class LocalTelemetry(private val context: Context) {

    private val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val pm = context.packageManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val labelCache = ConcurrentHashMap<String, String>()
    private val iconCache = ConcurrentHashMap<String, Drawable>()
    private val appFlagsCache = ConcurrentHashMap<String, Int>()

    private val netLock = Any()
    private var prevRxBytes: Long = -1L
    private var prevTxBytes: Long = -1L
    private var prevNetTimeMs: Long = 0L

    val deviceTitle: String = "${Build.MANUFACTURER.uppercase()} ${Build.MODEL}"
    val osSummary: String = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"

    fun readDashboardSnapshot(): DashboardSnapshot {
        return DashboardSnapshot(
            adbMode = false,
            deviceTitle = deviceTitle,
            osSummary = osSummary,
            cpu = readLocalCpu(),
            gpu = GpuState(available = false),
            network = readNetwork(),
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

    fun readNetwork(): NetworkState {
        val nowMs = SystemClock.elapsedRealtime()
        val rxNow = TrafficStats.getTotalRxBytes()
        val txNow = TrafficStats.getTotalTxBytes()

        var rxRate = 0L
        var txRate = 0L

        synchronized(netLock) {
            if (rxNow != TrafficStats.UNSUPPORTED.toLong() && txNow != TrafficStats.UNSUPPORTED.toLong()) {
                if (prevRxBytes >= 0L && prevTxBytes >= 0L && nowMs > prevNetTimeMs) {
                    val dtMs = (nowMs - prevNetTimeMs).coerceAtLeast(100L)
                    val dRx = (rxNow - prevRxBytes).coerceAtLeast(0L)
                    val dTx = (txNow - prevTxBytes).coerceAtLeast(0L)
                    rxRate = (dRx * 1000L) / dtMs
                    txRate = (dTx * 1000L) / dtMs
                }
                prevRxBytes = rxNow
                prevTxBytes = txNow
                prevNetTimeMs = nowMs
            }
        }

        val (connType, detail) = readConnectivityInfo()
        return NetworkState(
            rxBytesPerSec = rxRate,
            txBytesPerSec = txRate,
            connectionType = connType,
            detail = detail
        )
    }

    private fun readConnectivityInfo(): Pair<String, String> {
        return runCatching {
            val active = cm.activeNetwork ?: return "Offline" to "Keine aktive Verbindung"
            val caps = cm.getNetworkCapabilities(active) ?: return "Offline" to ""
            val hasVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            val base = when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WLAN"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobilfunk"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                hasVpn -> "VPN"
                else -> "Verbunden"
            }
            val downMbps = caps.linkDownstreamBandwidthKbps / 1000
            val detail = buildString {
                if (hasVpn && base != "VPN") append("VPN aktiv")
                if (downMbps > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("Link ~${downMbps} Mbps")
                }
            }
            base to detail
        }.getOrDefault("Unbekannt" to "")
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
     * Fallback-Liste aller installierten Benutzer-Apps (+ eingefrorene Apps), falls ADB noch nicht gekoppelt ist.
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
            val disabled = !info.enabled
            if (!isUser && !disabled && pkg != "com.mi.android.globallauncher") return@mapNotNull null
            ProcessInfo(
                pid = 0,
                processName = pkg,
                packageName = pkg,
                label = getAppLabel(pkg),
                pssKb = 0L,
                rssKb = 0L,
                protectionLevel = getProtectionLevel(pkg, isSystem),
                isSystemApp = isSystem,
                isUserApp = isUser,
                isDisabled = disabled
            )
        }.sortedBy { it.label.lowercase() }
    }

    /**
     * Liest alle deaktivierten/eingefrorenen Apps aus dem PackageManager (auch wenn sie nicht laufen).
     */
    fun readDisabledApps(extraDisabledPackages: Set<String> = emptySet()): List<ProcessInfo> {
        val result = linkedMapOf<String, ProcessInfo>()
        val installed = runCatching {
            pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES)
        }.getOrDefault(emptyList())

        for (info in installed) {
            val pkg = info.packageName
            val isDisabled = !info.enabled || pkg in extraDisabledPackages
            if (!isDisabled) continue
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSys = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isUser = !isSystem || isUpdatedSys
            result[pkg] = ProcessInfo(
                pid = 0,
                processName = pkg,
                packageName = pkg,
                label = getAppLabel(pkg),
                pssKb = 0L,
                rssKb = 0L,
                protectionLevel = getProtectionLevel(pkg, isSystem),
                isSystemApp = isSystem,
                isUserApp = isUser,
                isDisabled = true
            )
        }

        for (pkg in extraDisabledPackages) {
            if (pkg !in result) {
                val isSys = isSystemApp(pkg)
                result[pkg] = ProcessInfo(
                    pid = 0,
                    processName = pkg,
                    packageName = pkg,
                    label = getAppLabel(pkg),
                    pssKb = 0L,
                    rssKb = 0L,
                    protectionLevel = getProtectionLevel(pkg, isSys),
                    isSystemApp = isSys,
                    isUserApp = !isSys,
                    isDisabled = true
                )
            }
        }

        return result.values.sortedBy { it.label.lowercase() }
    }

    /**
     * Liefert alle verwaltbaren Apps (Benutzer-Apps + alle eingefrorenen Apps, optional System-Apps)
     * für den Windows-11-Tab „Autostart-Apps“.
     */
    fun readManagedApps(
        extraDisabledPackages: Set<String> = emptySet(),
        includeSystem: Boolean = false
    ): List<ProcessInfo> {
        val result = linkedMapOf<String, ProcessInfo>()
        val installed = runCatching {
            pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrDefault(emptyList())

        for (info in installed) {
            val pkg = info.packageName
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSys = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isUser = !isSystem || isUpdatedSys
            val disabled = !info.enabled || pkg in extraDisabledPackages
            if (!includeSystem && !isUser && !disabled) continue
            result[pkg] = ProcessInfo(
                pid = 0,
                processName = pkg,
                packageName = pkg,
                label = getAppLabel(pkg),
                pssKb = 0L,
                rssKb = 0L,
                protectionLevel = getProtectionLevel(pkg, isSystem),
                isSystemApp = isSystem,
                isUserApp = isUser,
                isDisabled = disabled
            )
        }

        for (pkg in extraDisabledPackages) {
            if (pkg !in result) {
                val isSys = isSystemApp(pkg)
                result[pkg] = ProcessInfo(
                    pid = 0,
                    processName = pkg,
                    packageName = pkg,
                    label = getAppLabel(pkg),
                    pssKb = 0L,
                    rssKb = 0L,
                    protectionLevel = getProtectionLevel(pkg, isSys),
                    isSystemApp = isSys,
                    isUserApp = !isSys,
                    isDisabled = true
                )
            }
        }

        return result.values.sortedWith(
            compareByDescending<ProcessInfo> { it.isDisabled }.thenBy { it.label.lowercase() }
        )
    }

    fun getAppLabel(packageName: String): String {
        val basePkg = packageName.substringBefore(':')
        return labelCache.getOrPut(basePkg) {
            runCatching {
                val ai = pm.getApplicationInfo(basePkg, PackageManager.MATCH_DISABLED_COMPONENTS)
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

    fun getPackageForUid(uid: Int): String? = runCatching {
        pm.getPackagesForUid(uid)?.firstOrNull()
    }.getOrNull()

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
            pm.getApplicationInfo(basePkg, PackageManager.MATCH_DISABLED_COMPONENTS).flags
                .also { appFlagsCache[basePkg] = it }
        }.getOrElse { return true }
        return (flags and ApplicationInfo.FLAG_SYSTEM) != 0
    }

    fun isUserApp(packageName: String): Boolean {
        val basePkg = packageName.substringBefore(':')
        if (!basePkg.contains('.')) return false
        val flags = appFlagsCache[basePkg] ?: runCatching {
            pm.getApplicationInfo(basePkg, PackageManager.MATCH_DISABLED_COMPONENTS).flags
                .also { appFlagsCache[basePkg] = it }
        }.getOrElse { return false }
        val isSys = (flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isUpdatedSys = (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        return !isSys || isUpdatedSys
    }

    fun isAppDisabled(packageName: String): Boolean {
        val basePkg = packageName.substringBefore(':')
        return runCatching {
            !pm.getApplicationInfo(basePkg, PackageManager.MATCH_DISABLED_COMPONENTS).enabled
        }.getOrDefault(false)
    }

    fun getProtectionLevel(processOrPkg: String, isSystemHint: Boolean? = null): ProtectionLevel {
        if (isHardLockedProcess(processOrPkg)) return ProtectionLevel.HARD_LOCKED
        val isSys = isSystemHint ?: isSystemApp(processOrPkg)
        return if (isSys) ProtectionLevel.SYSTEM_WARN else ProtectionLevel.NONE
    }

    private fun readLongFile(path: String): Long =
        runCatching { File(path).readText().trim().toLong() }.getOrDefault(0L)

    companion object {
        /**
         * Bootloop- und OS-kritische Kernprozesse: bleiben immer hart gesperrt.
         */
        private val HARD_LOCKED_EXACT = setOf(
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
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.android.inputmethod.latin",
            "com.google.android.inputmethod.latin",
            "com.coretask.monitor"
        )

        fun isHardLockedProcess(processOrPkg: String): Boolean {
            val base = processOrPkg.substringBefore(':').trim()
            if (base in HARD_LOCKED_EXACT) return true
            if (!base.contains('.')) return true // Native System-Daemons ohne Paketnamen
            if (base == "android" || base.startsWith("com.android.providers.settings")) return true
            return false
        }
    }
}
