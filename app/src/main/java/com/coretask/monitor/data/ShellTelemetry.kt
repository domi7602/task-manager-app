package com.coretask.monitor.data

import com.coretask.monitor.adb.AdbManager

/**
 * Liest tiefe System-Telemetrie und führt Prozess- & Service-Aktionen über unseren eigenen
 * eingebauten ADB-Client aus (UID 2000 — ohne Root und ohne Shizuku).
 */
class ShellTelemetry(
    private val adb: AdbManager,
    private val local: LocalTelemetry
) {
    private data class CpuTimes(val total: Long, val idle: Long)

    private val cpuLock = Any()
    private var prevCpuMap: Map<String, CpuTimes> = emptyMap()
    @Volatile
    private var cachedDeviceHeader: Pair<String, String>? = null
    @Volatile
    private var cachedSoc: String? = null

    /**
     * Lädt alle Dashboard-Livewerte (CPU, GPU, RAM/ZRAM, Thermal HAL) in EINEM ADB-Shell-Aufruf.
     */
    suspend fun readDashboardSnapshot(): DashboardSnapshot? {
        if (!adb.isConnected) return null

        val needProps = cachedDeviceHeader == null
        val propSnippet = if (needProps) {
            """
            echo "===PROPS==="
            echo "market=$(getprop ro.product.marketname)"
            echo "model=$(getprop ro.product.model)"
            echo "android=$(getprop ro.build.version.release)"
            echo "sdk=$(getprop ro.build.version.sdk)"
            echo "os=$(getprop ro.mi.os.version.incremental)"
            echo "osname=$(getprop ro.mi.os.version.name)"
            echo "soc=$(getprop ro.soc.model)"
            """.trimIndent()
        } else ""

        val cmd = """
            $propSnippet
            echo "===STAT==="
            head -n 16 /proc/stat
            echo "===FREQ==="
            for c in /sys/devices/system/cpu/cpu[0-9]*; do
              n=${'$'}(basename "${'$'}c")
              cur=${'$'}(cat "${'$'}c/cpufreq/scaling_cur_freq" 2>/dev/null || echo 0)
              max=${'$'}(cat "${'$'}c/cpufreq/cpuinfo_max_freq" 2>/dev/null || echo 0)
              echo "${'$'}n ${'$'}cur ${'$'}max"
            done
            echo "===GPU==="
            if [ -r /sys/class/kgsl/kgsl-3d0/gpubusy ]; then
              echo "vendor=adreno"
              echo "busy=${'$'}(cat /sys/class/kgsl/kgsl-3d0/gpubusy 2>/dev/null)"
              echo "cur=${'$'}(cat /sys/class/kgsl/kgsl-3d0/gpuclk 2>/dev/null)"
              echo "max=${'$'}(cat /sys/class/kgsl/kgsl-3d0/max_gpuclk 2>/dev/null)"
              echo "model=${'$'}(cat /sys/class/kgsl/kgsl-3d0/gpu_model 2>/dev/null)"
            elif [ -d /sys/class/misc/mali0 ]; then
              echo "vendor=mali"
              util=${'$'}(cat /sys/class/misc/mali0/device/utilisation 2>/dev/null || cat /sys/class/misc/mali0/device/utilization 2>/dev/null)
              echo "util=${'$'}util"
              cur=${'$'}(cat /sys/class/misc/mali0/device/devfreq/*/cur_freq 2>/dev/null | head -n 1)
              [ -z "${'$'}cur" ] && cur=${'$'}(cat /sys/class/devfreq/*/cur_freq 2>/dev/null | head -n 1)
              echo "cur=${'$'}{cur:-0}"
              max=${'$'}(cat /sys/class/misc/mali0/device/devfreq/*/max_freq 2>/dev/null | head -n 1)
              [ -z "${'$'}max" ] && max=${'$'}(cat /sys/class/devfreq/*/max_freq 2>/dev/null | head -n 1)
              echo "max=${'$'}{max:-0}"
            fi
            echo "vulkan=${'$'}(getprop ro.hardware.vulkan)"
            dumpsys gpu 2>/dev/null | head -n 45
            echo "===UPTIME==="
            uptime
            echo "===MEM==="
            grep -E '^(MemTotal|MemFree|MemAvailable|Cached|SwapTotal|SwapFree):' /proc/meminfo
            echo "===THERMAL==="
            dumpsys thermalservice 2>/dev/null | head -n 90
        """.trimIndent()

        val raw = adb.exec(cmd, timeoutMs = 6000) ?: return null
        val sections = splitSections(raw)

        if (needProps) {
            parseProps(sections["PROPS"].orEmpty())
        }

        val cpu = parseCpu(
            statText = sections["STAT"].orEmpty(),
            freqText = sections["FREQ"].orEmpty(),
            uptimeText = sections["UPTIME"].orEmpty()
        )
        val gpu = parseGpu(sections["GPU"].orEmpty())
        val ram = parseMeminfo(sections["MEM"].orEmpty())
        val (thermalStatus, thermals) = parseThermal(sections["THERMAL"].orEmpty())
        val battery = local.readBattery()
        val storage = local.readStorage()
        val network = local.readNetwork()

        val (devTitle, osSum) = cachedDeviceHeader ?: (local.deviceTitle to local.osSummary)
        return DashboardSnapshot(
            adbMode = true,
            deviceTitle = devTitle,
            osSummary = osSum,
            cpu = cpu,
            gpu = gpu,
            network = network,
            ram = ram,
            battery = battery,
            storage = storage,
            thermals = thermals,
            thermalStatus = thermalStatus
        )
    }

    /**
     * Lädt die echte Prozessliste inkl. PSS, RSS, Live-CPU-% UND deaktivierten Paketen (so gehen eingefrorene Apps nie verloren).
     */
    suspend fun readProcesses(): List<ProcessInfo>? {
        if (!adb.isConnected) return null

        val cmd = """
            echo "===MEMINFO==="
            dumpsys meminfo 2>/dev/null | awk '/^Total (RSS|PSS) by process:/{p=1;print;next} /^Total (RSS|PSS) by OOM/{p=0} p{print}'
            echo "===TOP==="
            top -b -n 1 -o PID,%CPU,ARGS -m 60 2>/dev/null
            echo "===DISABLED==="
            pm list packages -d 2>/dev/null
        """.trimIndent()

        val raw = adb.exec(cmd, timeoutMs = 10000) ?: return null
        val sections = splitSections(raw)

        val cpuByPid = parseTopCpu(sections["TOP"].orEmpty())
        val memEntries = parseDumpsysMeminfoProcesses(sections["MEMINFO"].orEmpty())
        val disabledPkgs = parseDisabledPackageList(sections["DISABLED"].orEmpty())

        val runningPkgs = mutableSetOf<String>()
        val runningList = memEntries.map { entry ->
            val pkg = entry.processName.substringBefore(':')
            runningPkgs.add(pkg)
            val isSys = local.isSystemApp(pkg)
            val isDis = pkg in disabledPkgs || local.isAppDisabled(pkg)
            ProcessInfo(
                pid = entry.pid,
                processName = entry.processName,
                packageName = pkg,
                label = local.getAppLabel(pkg),
                pssKb = entry.pssKb,
                rssKb = entry.rssKb,
                cpuPercent = cpuByPid[entry.pid] ?: 0f,
                protectionLevel = local.getProtectionLevel(entry.processName, isSys),
                isSystemApp = isSys,
                isUserApp = local.isUserApp(pkg),
                isDisabled = isDis
            )
        }

        // Eingefrorene Apps (laufen nicht -> fehlen in dumpsys meminfo) gezielt anhängen
        val disabledOnly = local.readDisabledApps(disabledPkgs).filter { it.packageName !in runningPkgs }

        return (runningList + disabledOnly).sortedWith(
            compareBy<ProcessInfo> { it.isDisabled && it.pid == 0 }
                .thenByDescending { if (it.pssKb > 0) it.pssKb else it.rssKb }
        )
    }

    /**
     * Detail-RAM-Aufschlüsselung + aktueller Standby-Bucket & Hintergrund-Status.
     */
    suspend fun readProcessDetail(pid: Int, processName: String): ProcessDetail? {
        if (!adb.isConnected) return null
        val pkg = sanitizePkg(processName)
        val cmd = buildString {
            if (pid > 0) {
                appendLine("echo \"===MEM===\"")
                appendLine("dumpsys meminfo $pid 2>/dev/null")
            }
            if (pkg != null) {
                appendLine("echo \"===BUCKET===\"")
                appendLine("am get-standby-bucket $pkg 2>/dev/null")
                appendLine("echo \"===APPOPS===\"")
                appendLine("cmd appops get $pkg RUN_ANY_IN_BACKGROUND 2>/dev/null")
            }
        }
        val raw = adb.exec(cmd, timeoutMs = 6000) ?: return null
        val sections = splitSections(raw)
        val memRaw = sections["MEM"].orEmpty()

        fun extractInt(regex: Regex): Long =
            regex.find(memRaw)?.groupValues?.getOrNull(1)?.replace(",", "")?.toLongOrNull() ?: 0L

        val bucket = parseStandbyBucket(sections["BUCKET"].orEmpty())
        val appOpsText = sections["APPOPS"].orEmpty()
        val isBgRestricted = appOpsText.contains("ignore", ignoreCase = true) ||
            appOpsText.contains("deny", ignoreCase = true) ||
            bucket.equals("Restricted", ignoreCase = true)

        return ProcessDetail(
            pid = pid,
            processName = processName,
            javaHeapKb = extractInt(Regex("""Java Heap:\s+([0-9,]+)""")),
            nativeHeapKb = extractInt(Regex("""Native Heap:\s+([0-9,]+)""")),
            codeKb = extractInt(Regex("""Code:\s+([0-9,]+)""")),
            graphicsKb = extractInt(Regex("""Graphics:\s+([0-9,]+)""")),
            privateOtherKb = extractInt(Regex("""Private Other:\s+([0-9,]+)""")),
            totalPssKb = extractInt(Regex("""TOTAL PSS:\s+([0-9,]+)""")),
            totalRssKb = extractInt(Regex("""TOTAL RSS:\s+([0-9,]+)""")),
            totalSwapPssKb = extractInt(Regex("""TOTAL SWAP PSS:\s+([0-9,]+)""")),
            viewsCount = extractInt(Regex("""Views:\s+([0-9,]+)""")).toInt(),
            activitiesCount = extractInt(Regex("""Activities:\s+([0-9,]+)""")).toInt(),
            standbyBucket = bucket,
            isBgRestricted = isBgRestricted
        )
    }

    /**
     * Liest alle laufenden Hintergrund-Services und aktiven WakeLocks / Suspend Blockers.
     */
    suspend fun readServicesAndWakeLocks(): Pair<List<ServiceInfo>, List<WakeLockInfo>>? {
        if (!adb.isConnected) return null
        val cmd = """
            echo "===SERVICES==="
            dumpsys activity services 2>/dev/null | grep -E "ServiceRecord\{|app=ProcessRecord\{"
            echo "===POWER==="
            dumpsys power 2>/dev/null | grep -A 30 "Wake Locks:"
        """.trimIndent()
        val raw = adb.exec(cmd, timeoutMs = 8000) ?: return null
        val sections = splitSections(raw)
        val services = parseServices(sections["SERVICES"].orEmpty()).map { srv ->
            val isSys = local.isSystemApp(srv.packageName)
            srv.copy(
                appLabel = local.getAppLabel(srv.packageName),
                isSystemApp = isSys,
                protectionLevel = local.getProtectionLevel(srv.packageName, isSys)
            )
        }
        val wakeLocks = parseWakeLocks(sections["POWER"].orEmpty()).map { wl ->
            val uid = Regex("""uid=(\d+)""").find(wl.detail)?.groupValues?.get(1)?.toIntOrNull()
            val pkg = wl.packageName ?: uid?.let { local.getPackageForUid(it) }
            if (pkg != null) {
                val isSys = local.isSystemApp(pkg)
                wl.copy(
                    packageName = pkg,
                    appLabel = local.getAppLabel(pkg),
                    protectionLevel = local.getProtectionLevel(pkg, isSys)
                )
            } else wl
        }
        return services to wakeLocks
    }

    // --- Aktionen (ohne Root, via eingebautem ADB) ---

    suspend fun forceStop(packageName: String): Result<String> {
        val pkg = sanitizePkg(packageName) ?: return Result.failure(IllegalArgumentException("Ungültiges Paket"))
        val out = adb.exec("am force-stop $pkg && echo OK") ?: return Result.failure(IllegalStateException("ADB getrennt"))
        return if (out.contains("OK")) Result.success("Beendet: $pkg")
        else Result.failure(IllegalStateException(out.trim().ifEmpty { "Fehlgeschlagen" }))
    }

    suspend fun setDisabled(packageName: String, disable: Boolean): Result<String> {
        val pkg = sanitizePkg(packageName) ?: return Result.failure(IllegalArgumentException("Ungültiges Paket"))
        val cmd = if (disable) "pm disable-user --user 0 $pkg" else "pm enable $pkg"
        val out = adb.exec(cmd) ?: return Result.failure(IllegalStateException("ADB getrennt"))
        return if (out.contains("new state", ignoreCase = true)) {
            Result.success(if (disable) "Eingefroren: $pkg" else "Wieder aktiviert: $pkg")
        } else {
            Result.failure(IllegalStateException(out.trim().ifEmpty { "Aktion vom System nicht erlaubt" }))
        }
    }

    suspend fun restrictBackground(packageName: String, restrict: Boolean): Result<String> {
        val pkg = sanitizePkg(packageName) ?: return Result.failure(IllegalArgumentException("Ungültiges Paket"))
        val mode = if (restrict) "ignore" else "allow"
        val bucket = if (restrict) "restricted" else "active"
        val cmd = "cmd appops set $pkg RUN_ANY_IN_BACKGROUND $mode; cmd appops set $pkg RUN_IN_BACKGROUND $mode 2>/dev/null; am set-standby-bucket $pkg $bucket && echo OK"
        val out = adb.exec(cmd) ?: return Result.failure(IllegalStateException("ADB getrennt"))
        return if (out.contains("OK")) {
            Result.success(if (restrict) "Hintergrund eingeschränkt ($pkg)" else "Hintergrund freigegeben ($pkg)")
        } else {
            Result.failure(IllegalStateException(out.trim().ifEmpty { "Fehlgeschlagen" }))
        }
    }

    suspend fun stopService(packageName: String, componentShort: String): Result<String> {
        val comp = sanitizeComponent(packageName, componentShort)
            ?: return Result.failure(IllegalArgumentException("Ungültige Service-Komponente"))
        val out = adb.exec("am stopservice $comp") ?: return Result.failure(IllegalStateException("ADB getrennt"))
        val trimmed = out.trim()
        return when {
            trimmed.contains("Service stopped", ignoreCase = true) -> Result.success("Service gestoppt")
            trimmed.contains("was not stopped", ignoreCase = true) -> Result.failure(
                IllegalStateException("Service ist aktiv gebunden — nutze „App Force-Stop“ oder „Komponente deaktivieren“.")
            )
            trimmed.contains("Exception", ignoreCase = true) || trimmed.contains("Error", ignoreCase = true) ->
                Result.failure(IllegalStateException(trimmed.take(180)))
            else -> Result.success(trimmed.ifEmpty { "Stop-Signal gesendet" })
        }
    }

    suspend fun setComponentDisabled(packageName: String, componentShort: String, disable: Boolean): Result<String> {
        val comp = sanitizeComponent(packageName, componentShort)
            ?: return Result.failure(IllegalArgumentException("Ungültige Service-Komponente"))
        val cmd = if (disable) "pm disable-user --user 0 $comp" else "pm enable $comp"
        val out = adb.exec(cmd) ?: return Result.failure(IllegalStateException("ADB getrennt"))
        val trimmed = out.trim()
        return if (trimmed.contains("new state", ignoreCase = true)) {
            Result.success(if (disable) "Komponente deaktiviert" else "Komponente aktiviert")
        } else {
            val hint = if (trimmed.contains("SecurityException", ignoreCase = true) || trimmed.contains("Permission", ignoreCase = true)) {
                "Android/HyperOS blockiert Komponenten-Disable ohne Root — nutze „App einfrieren“ oder „Force-Stop“."
            } else {
                trimmed.ifEmpty { "Komponente konnte nicht geändert werden" }
            }
            Result.failure(IllegalStateException(hint))
        }
    }

    suspend fun runCustomShell(command: String): String {
        return adb.exec(command, timeoutMs = 8000) ?: "Nicht verbunden."
    }

    suspend fun readDisabledPackagesSet(): Set<String>? {
        if (!adb.isConnected) return null
        val raw = adb.exec("pm list packages -d 2>/dev/null", timeoutMs = 6000) ?: return null
        return parseDisabledPackageList(raw)
    }

    suspend fun launchApp(packageName: String): Result<String> {
        val pkg = sanitizePkg(packageName) ?: return Result.failure(IllegalArgumentException("Ungültiges Paket"))
        val out = adb.exec("monkey -p $pkg -c android.intent.category.LAUNCHER 1 2>&1")
            ?: return Result.failure(IllegalStateException("ADB getrennt"))
        return if (out.contains("Events injected", ignoreCase = true)) {
            Result.success("Gestartet: $pkg")
        } else {
            Result.failure(IllegalStateException(out.trim().ifEmpty { "App konnte nicht gestartet werden" }))
        }
    }

    // --- Parser & Validatoren (internal für JUnit-Tests) ---

    internal fun splitSections(raw: String): Map<String, String> = Companion.splitSections(raw)

    private fun parseProps(text: String) {
        val map = text.lineSequence().mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
        }.toMap()
        val market = map["market"].orEmpty().ifEmpty { map["model"].orEmpty() }.ifEmpty { local.deviceTitle }
        val androidVer = map["android"].orEmpty()
        val sdk = map["sdk"].orEmpty()
        val osRaw = map["os"].orEmpty().ifEmpty { map["osname"].orEmpty() }
        val os = if (osRaw.startsWith("OS", ignoreCase = true)) osRaw.removePrefix("OS").removePrefix("os") else osRaw
        val osLine = buildString {
            if (os.isNotEmpty()) append("HyperOS $os · ")
            append("Android $androidVer")
            if (sdk.isNotEmpty()) append(" (SDK $sdk)")
        }
        cachedDeviceHeader = market to osLine
        cachedSoc = map["soc"].orEmpty().ifEmpty { null }
    }

    private fun parseCpu(statText: String, freqText: String, uptimeText: String): CpuState {
        val curTimes = parseCpuStatSnapshot(statText)
        val prevSnapshot = synchronized(cpuLock) {
            val prev = prevCpuMap
            prevCpuMap = curTimes
            prev
        }

        fun usageFor(key: String): Float {
            val now = curTimes[key] ?: return 0f
            val prev = prevSnapshot[key] ?: return 0f
            val dTotal = now.total - prev.total
            val dIdle = now.idle - prev.idle
            if (dTotal <= 0L) return 0f
            return (((dTotal - dIdle) * 100f) / dTotal).coerceIn(0f, 100f)
        }

        val totalUsage = usageFor("cpu")

        val freqMap = mutableMapOf<Int, Pair<Long, Long>>()
        for (line in freqText.lineSequence()) {
            val parts = line.trim().split(Regex("""\s+"""))
            if (parts.size >= 3 && parts[0].startsWith("cpu")) {
                val id = parts[0].removePrefix("cpu").toIntOrNull() ?: continue
                freqMap[id] = (parts[1].toLongOrNull() ?: 0L) to (parts[2].toLongOrNull() ?: 0L)
            }
        }

        val coreIds = (freqMap.keys + curTimes.keys.mapNotNull { it.removePrefix("cpu").toIntOrNull() })
            .toSortedSet()
        val cores = coreIds.map { id ->
            val (cur, max) = freqMap[id] ?: (0L to 0L)
            val usage = usageFor("cpu$id")
            CpuCoreInfo(id = id, curKHz = cur, maxKHz = max, usagePercent = usage)
        }

        val loadMatch = Regex("""load average:\s*([0-9., ]+)""").find(uptimeText)
        val upMatch = Regex("""up\s+([^,]+)""").find(uptimeText)
        return CpuState(
            totalUsagePercent = totalUsage,
            cores = cores,
            loadAverage = loadMatch?.groupValues?.get(1)?.trim() ?: "--",
            uptimeText = upMatch?.groupValues?.get(1)?.trim() ?: "--",
            socName = cachedSoc ?: ""
        )
    }

    private fun parseCpuStatSnapshot(statText: String): Map<String, CpuTimes> {
        val curTimes = mutableMapOf<String, CpuTimes>()
        for (line in statText.lineSequence()) {
            if (!line.startsWith("cpu")) continue
            val parts = line.trim().split(Regex("""\s+"""))
            if (parts.size < 5) continue
            val key = parts[0]
            val user = parts[1].toLongOrNull() ?: 0L
            val nice = parts[2].toLongOrNull() ?: 0L
            val system = parts[3].toLongOrNull() ?: 0L
            val idle = parts[4].toLongOrNull() ?: 0L
            val iowait = parts.getOrNull(5)?.toLongOrNull() ?: 0L
            val irq = parts.getOrNull(6)?.toLongOrNull() ?: 0L
            val softirq = parts.getOrNull(7)?.toLongOrNull() ?: 0L
            val steal = parts.getOrNull(8)?.toLongOrNull() ?: 0L
            val total = user + nice + system + idle + iowait + irq + softirq + steal
            curTimes[key] = CpuTimes(total, idle + iowait)
        }
        return curTimes
    }

    internal data class MemProcEntry(val pid: Int, val processName: String, var pssKb: Long, var rssKb: Long)

    companion object {
        internal fun sanitizePkg(pkg: String): String? {
            val clean = pkg.substringBefore(':').trim()
            return if (clean.matches(Regex("""[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+"""))) clean else null
        }

        internal fun sanitizeComponent(packageName: String, componentShort: String): String? {
            val pkg = sanitizePkg(packageName) ?: return null
            // Entfernt ggf. isolierte Prozess-Instanzsuffixe wie ":0" (z. B. Chromium SandboxedProcessService0:0)
            val rawComp = componentShort.trim().substringBefore(':')
            val fullClass = if (rawComp.startsWith(".")) "$pkg$rawComp" else rawComp
            return if (fullClass.matches(Regex("""[a-zA-Z0-9_.$]+""")) && fullClass.contains('.')) {
                "$pkg/$fullClass"
            } else null
        }

        internal fun splitSections(raw: String): Map<String, String> {
            val result = mutableMapOf<String, StringBuilder>()
            var current: String? = null
            for (line in raw.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("===") && trimmed.endsWith("===") && trimmed.length > 6) {
                    current = trimmed.removeSurrounding("===")
                    result.putIfAbsent(current, StringBuilder())
                } else if (current != null) {
                    result[current]?.append(line)?.append('\n')
                }
            }
            return result.mapValues { it.value.toString() }
        }

        internal fun parseGpu(text: String): GpuState {
            if (text.isBlank()) return GpuState(available = false)
            val map = text.lineSequence().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0 && !line.contains(":")) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
            }.toMap()
            val vendor = map["vendor"].orEmpty()

            fun toMhz(raw: String?): Int {
                val v = raw?.trim()?.toLongOrNull() ?: return 0
                return when {
                    v >= 1_000_000L -> (v / 1_000_000L).toInt() // Hz -> MHz
                    v >= 10_000L -> (v / 1000L).toInt()         // kHz -> MHz
                    else -> v.toInt()
                }
            }

            // dumpsys gpu Daten (funktioniert auch unter Android 16 SELinux ohne Root!)
            val globalMem = Regex("""Global total:\s*(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val activeProcs = Regex("""Proc\s+\d+\s+total:\s*\d+""").findAll(text).count()
            val gameDriver = Regex("""Stable Game Driver:\s*([^\s]+)""").find(text)?.groupValues?.get(1).orEmpty()
            val vulkanHint = map["vulkan"].orEmpty()

            val fallbackModel = buildString {
                if (vulkanHint.isNotBlank()) append(vulkanHint.uppercase())
                if (gameDriver.isNotBlank() && gameDriver != "unsupported") {
                    val shortDrv = gameDriver.substringAfter("com.").substringBefore(".gamedriver")
                    if (isNotEmpty()) append(" · ")
                    append(shortDrv)
                }
            }.ifBlank { "GPU" }

            return when (vendor) {
                "adreno" -> {
                    val busyParts = map["busy"].orEmpty().trim().split(Regex("""\s+"""))
                    val busy = busyParts.getOrNull(0)?.toLongOrNull() ?: 0L
                    val total = busyParts.getOrNull(1)?.toLongOrNull() ?: 0L
                    val pct = if (total > 0L) ((busy * 100f) / total).coerceIn(0f, 100f) else null
                    val curMhz = toMhz(map["cur"])
                    val maxMhz = toMhz(map["max"])
                    val model = map["model"].orEmpty().ifBlank { "Adreno GPU" }
                    GpuState(
                        available = pct != null || curMhz > 0 || maxMhz > 0 || globalMem > 0L,
                        usagePercent = pct,
                        curFreqMhz = curMhz,
                        maxFreqMhz = maxMhz,
                        memoryBytes = globalMem,
                        activeProcesses = activeProcs,
                        model = model
                    )
                }
                "mali" -> {
                    val utilRaw = Regex("""[-+]?[0-9]*\.?[0-9]+""").find(map["util"].orEmpty())?.value
                    val util = utilRaw?.toFloatOrNull()?.coerceIn(0f, 100f)
                    val curMhz = toMhz(map["cur"])
                    val maxMhz = toMhz(map["max"])
                    GpuState(
                        available = util != null || curMhz > 0 || globalMem > 0L,
                        usagePercent = util,
                        curFreqMhz = curMhz,
                        maxFreqMhz = maxMhz,
                        memoryBytes = globalMem,
                        activeProcesses = activeProcs,
                        model = "ARM Mali GPU"
                    )
                }
                else -> {
                    if (globalMem > 0L || activeProcs > 0) {
                        val maliHint = vulkanHint.equals("mali", ignoreCase = true) ||
                            gameDriver.contains("mali", ignoreCase = true) ||
                            gameDriver.contains("mediatek", ignoreCase = true)
                        GpuState(
                            available = true,
                            usagePercent = null,
                            memoryBytes = globalMem,
                            activeProcesses = activeProcs,
                            model = if (maliHint) "ARM Mali GPU" else fallbackModel
                        )
                    } else {
                        GpuState(available = false)
                    }
                }
            }
        }

        internal fun parseMeminfo(text: String): RamState {
            val values = mutableMapOf<String, Long>()
            for (line in text.lineSequence()) {
                val m = Regex("""^(\w+):\s+(\d+)""").find(line.trim()) ?: continue
                values[m.groupValues[1]] = m.groupValues[2].toLongOrNull() ?: 0L
            }
            return RamState(
                totalKb = values["MemTotal"] ?: 0L,
                availableKb = values["MemAvailable"] ?: 0L,
                freeKb = values["MemFree"] ?: 0L,
                cachedKb = values["Cached"] ?: 0L,
                swapTotalKb = values["SwapTotal"] ?: 0L,
                swapFreeKb = values["SwapFree"] ?: 0L
            )
        }

        internal fun parseThermal(text: String): Pair<Int, List<ThermalSensor>> {
            val status = Regex("""Thermal Status:\s*(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

            val limits = mutableMapOf<String, Float>()
            val threshRegex = Regex("""mName=([A-Za-z0-9_]+),\s*mHotThrottlingThresholds=\[([^\]]+)\]""")
            for (m in threshRegex.findAll(text)) {
                val name = m.groupValues[1]
                val firstNum = m.groupValues[2].split(',')
                    .mapNotNull { it.trim().toFloatOrNull() }
                    .firstOrNull { !it.isNaN() }
                if (firstNum != null) limits[name] = firstNum
            }

            val halSection = text.substringAfter("Current temperatures from HAL:", "")
                .substringBefore("Current cooling devices", "")
            val source = if (halSection.contains("Temperature{")) halSection else text

            val tempRegex = Regex("""Temperature\{mValue=([-0-9.]+),\s*mType=\d+,\s*mName=([A-Za-z0-9_]+),\s*mStatus=(\d+)\}""")
            val seen = linkedMapOf<String, ThermalSensor>()
            for (m in tempRegex.findAll(source)) {
                val temp = m.groupValues[1].toFloatOrNull() ?: continue
                val name = m.groupValues[2]
                val st = m.groupValues[3].toIntOrNull() ?: 0
                seen[name] = ThermalSensor(
                    name = name,
                    tempC = temp,
                    throttlingLimitC = limits[name],
                    status = st
                )
            }
            return status to seen.values.toList()
        }

        internal fun parseDumpsysMeminfoProcesses(text: String): List<MemProcEntry> {
            val byPid = linkedMapOf<Int, MemProcEntry>()
            var section = ""
            val lineRegex = Regex("""^\s*([0-9,]+)K:\s+([^\s(]+)\s+\(pid\s+(\d+)""")

            for (line in text.lineSequence()) {
                when {
                    line.startsWith("Total RSS by process:") -> { section = "RSS"; continue }
                    line.startsWith("Total PSS by process:") -> { section = "PSS"; continue }
                    line.startsWith("Total RSS by OOM") || line.startsWith("Total PSS by OOM") -> {
                        section = ""
                        continue
                    }
                }
                if (section.isEmpty()) continue
                val m = lineRegex.find(line) ?: continue
                val kb = m.groupValues[1].replace(",", "").toLongOrNull() ?: continue
                val name = m.groupValues[2]
                val pid = m.groupValues[3].toIntOrNull() ?: continue
                val entry = byPid.getOrPut(pid) { MemProcEntry(pid, name, 0L, 0L) }
                if (section == "RSS") entry.rssKb = kb
                if (section == "PSS") entry.pssKb = kb
            }
            return byPid.values.toList()
        }

        internal fun parseTopCpu(text: String): Map<Int, Float> {
            val map = mutableMapOf<Int, Float>()
            val rowRegex = Regex("""^\s*(\d+)\s+([0-9.]+)\s+""")
            for (line in text.lineSequence()) {
                val m = rowRegex.find(line) ?: continue
                val pid = m.groupValues[1].toIntOrNull() ?: continue
                val cpu = m.groupValues[2].toFloatOrNull() ?: continue
                map[pid] = cpu
            }
            return map
        }

        internal fun parseDisabledPackageList(text: String): Set<String> {
            val set = mutableSetOf<String>()
            for (line in text.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("package:")) {
                    val pkg = trimmed.removePrefix("package:").trim()
                    if (pkg.isNotEmpty()) set.add(pkg)
                }
            }
            return set
        }

        internal fun parseStandbyBucket(text: String): String {
            val num = Regex("""\b(\d+)\b""").find(text)?.groupValues?.get(1)?.toIntOrNull()
            if (num != null) {
                return when (num) {
                    in 0..5 -> "Exempt ($num)"
                    10 -> "Active"
                    20 -> "Working Set"
                    30 -> "Frequent"
                    40 -> "Rare"
                    45 -> "Restricted"
                    50 -> "Never"
                    else -> "Bucket $num"
                }
            }
            return text.trim().ifEmpty { "--" }
        }

        internal fun parseServices(text: String): List<ServiceInfo> {
            val list = mutableListOf<ServiceInfo>()
            var currentPkg = ""
            var currentComp = ""
            var currentClient = ""

            val srvRegex = Regex("""ServiceRecord\{[0-9a-f]+\s+u\d+\s+([^/]+)/([^\s\}]+)(?:\s+c:([^\s\}]+))?""")
            val appRegex = Regex("""app=ProcessRecord\{[0-9a-f]+\s+(\d+):""")

            for (line in text.lineSequence()) {
                val sm = srvRegex.find(line)
                if (sm != null) {
                    currentPkg = sm.groupValues[1]
                    currentComp = sm.groupValues[2]
                    currentClient = sm.groupValues.getOrElse(3) { "" }
                    continue
                }
                val am = appRegex.find(line)
                if (am != null && currentPkg.isNotEmpty()) {
                    val pid = am.groupValues[1].toIntOrNull() ?: 0
                    list.add(ServiceInfo(currentPkg, currentComp, pid, currentClient))
                    currentPkg = ""
                }
            }
            return list.sortedBy { it.packageName }
        }

        internal fun parseWakeLocks(text: String): List<WakeLockInfo> {
            val list = mutableListOf<WakeLockInfo>()
            var inSuspend = false
            val pkgRegex = Regex("""pkg=([a-zA-Z0-9_.]+)""")
            for (line in text.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("Suspend Blockers:")) {
                    inSuspend = true
                    continue
                }
                if (trimmed.isEmpty() || trimmed.startsWith("Display Power:")) {
                    if (inSuspend && trimmed.startsWith("Display Power:")) break
                    continue
                }
                if (!inSuspend && (trimmed.startsWith("PARTIAL_WAKE_LOCK") ||
                        trimmed.startsWith("FULL_WAKE_LOCK") ||
                        trimmed.startsWith("SCREEN_") ||
                        trimmed.startsWith("DOZE_"))) {
                    val name = trimmed.substringBefore(" ").trim()
                    val pkg = pkgRegex.find(trimmed)?.groupValues?.get(1)
                    list.add(WakeLockInfo(name, trimmed, isSuspendBlocker = false, packageName = pkg))
                } else if (inSuspend && trimmed.contains("ref count=")) {
                    val name = trimmed.substringBefore(":").trim()
                    val detail = trimmed.substringAfter(":").trim()
                    list.add(WakeLockInfo(name, detail, isSuspendBlocker = true))
                }
            }
            return list
        }
    }
}
