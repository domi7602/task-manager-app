package com.coretask.monitor.data

import com.coretask.monitor.adb.AdbManager

/**
 * Liest tiefe System-Telemetrie und führt Prozess-Aktionen über unseren eigenen
 * eingebauten ADB-Client aus (UID 2000 — ohne Root und ohne Shizuku).
 */
class ShellTelemetry(
    private val adb: AdbManager,
    private val local: LocalTelemetry
) {
    private data class CpuTimes(val total: Long, val idle: Long)

    private var prevCpuMap: Map<String, CpuTimes> = emptyMap()
    private var cachedDeviceHeader: Pair<String, String>? = null
    private var cachedSoc: String? = null

    /**
     * Lädt alle Dashboard-Livewerte in EINEM einzigen ADB-Shell-Aufruf (~70 ms).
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
            echo "os=$(getprop ro.mi.os.version.name)"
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
            echo "===UPTIME==="
            uptime
            echo "===MEM==="
            grep -E '^(MemTotal|MemFree|MemAvailable|Cached|SwapTotal|SwapFree):' /proc/meminfo
            echo "===THERMAL==="
            dumpsys thermalservice 2>/dev/null | head -n 75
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
        val ram = parseMeminfo(sections["MEM"].orEmpty())
        val (thermalStatus, thermals) = parseThermal(sections["THERMAL"].orEmpty())
        val battery = local.readBattery()
        val storage = local.readStorage()

        val (devTitle, osSum) = cachedDeviceHeader ?: (local.deviceTitle to local.osSummary)
        return DashboardSnapshot(
            adbMode = true,
            deviceTitle = devTitle,
            osSummary = osSum,
            cpu = cpu,
            ram = ram,
            battery = battery,
            storage = storage,
            thermals = thermals,
            thermalStatus = thermalStatus
        )
    }

    /**
     * Lädt die echte Prozessliste inkl. PSS, RSS und Live-CPU-% pro Prozess.
     */
    suspend fun readProcesses(): List<ProcessInfo>? {
        if (!adb.isConnected) return null

        val cmd = """
            echo "===MEMINFO==="
            dumpsys meminfo 2>/dev/null | awk '/^Total (RSS|PSS) by process:/{p=1;print;next} /^Total (RSS|PSS) by OOM/{p=0} p{print}'
            echo "===TOP==="
            top -b -n 1 -o PID,%CPU,ARGS -m 60 2>/dev/null
        """.trimIndent()

        val raw = adb.exec(cmd, timeoutMs = 10000) ?: return null
        val sections = splitSections(raw)

        val cpuByPid = parseTopCpu(sections["TOP"].orEmpty())
        val memEntries = parseDumpsysMeminfoProcesses(sections["MEMINFO"].orEmpty())

        return memEntries.map { entry ->
            val pkg = entry.processName.substringBefore(':')
            val isSys = local.isSystemApp(pkg)
            ProcessInfo(
                pid = entry.pid,
                processName = entry.processName,
                packageName = pkg,
                label = local.getAppLabel(pkg),
                pssKb = entry.pssKb,
                rssKb = entry.rssKb,
                cpuPercent = cpuByPid[entry.pid] ?: 0f,
                isProtected = LocalTelemetry.isProtectedProcess(entry.processName),
                isSystemApp = isSys,
                isUserApp = !isSys && pkg.contains('.'),
                isDisabled = local.isAppDisabled(pkg)
            )
        }.sortedByDescending { if (it.pssKb > 0) it.pssKb else it.rssKb }
    }

    /**
     * Detail-RAM-Aufschlüsselung für einen einzelnen Prozess (Java/Native/Graphics/Swap).
     */
    suspend fun readProcessDetail(pid: Int, processName: String): ProcessDetail? {
        if (!adb.isConnected || pid <= 0) return null
        val raw = adb.exec("dumpsys meminfo $pid", timeoutMs = 6000) ?: return null

        fun extractInt(regex: Regex): Long =
            regex.find(raw)?.groupValues?.getOrNull(1)?.replace(",", "")?.toLongOrNull() ?: 0L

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
            activitiesCount = extractInt(Regex("""Activities:\s+([0-9,]+)""")).toInt()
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
            dumpsys power 2>/dev/null | grep -A 25 "Wake Locks:"
        """.trimIndent()
        val raw = adb.exec(cmd, timeoutMs = 8000) ?: return null
        val sections = splitSections(raw)
        return parseServices(sections["SERVICES"].orEmpty()) to parseWakeLocks(sections["POWER"].orEmpty())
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
            Result.success(out.trim())
        } else {
            Result.failure(IllegalStateException(out.trim().ifEmpty { "Aktion nicht erlaubt" }))
        }
    }

    suspend fun restrictBackground(packageName: String, restrict: Boolean): Result<String> {
        val pkg = sanitizePkg(packageName) ?: return Result.failure(IllegalArgumentException("Ungültiges Paket"))
        val mode = if (restrict) "ignore" else "allow"
        val bucket = if (restrict) "restricted" else "active"
        val cmd = "cmd appops set $pkg RUN_ANY_IN_BACKGROUND $mode && am set-standby-bucket $pkg $bucket && echo OK"
        val out = adb.exec(cmd) ?: return Result.failure(IllegalStateException("ADB getrennt"))
        return if (out.contains("OK")) {
            Result.success(if (restrict) "Hintergrund eingeschränkt" else "Hintergrund freigegeben")
        } else {
            Result.failure(IllegalStateException(out.trim().ifEmpty { "Fehlgeschlagen" }))
        }
    }

    suspend fun runCustomShell(command: String): String {
        return adb.exec(command, timeoutMs = 8000) ?: "Nicht verbunden."
    }

    private fun sanitizePkg(pkg: String): String? {
        val clean = pkg.substringBefore(':').trim()
        return if (clean.matches(Regex("""[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+"""))) clean else null
    }

    // --- Parser ---

    private fun splitSections(raw: String): Map<String, String> {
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

    private fun parseProps(text: String) {
        val map = text.lineSequence().mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
        }.toMap()
        val market = map["market"].orEmpty().ifEmpty { map["model"].orEmpty() }.ifEmpty { local.deviceTitle }
        val androidVer = map["android"].orEmpty()
        val sdk = map["sdk"].orEmpty()
        val os = map["os"].orEmpty()
        val osLine = buildString {
            if (os.isNotEmpty()) append("HyperOS $os · ")
            append("Android $androidVer")
            if (sdk.isNotEmpty()) append(" (SDK $sdk)")
        }
        cachedDeviceHeader = market to osLine
        cachedSoc = map["soc"].orEmpty().ifEmpty { null }
    }

    private fun parseCpu(statText: String, freqText: String, uptimeText: String): CpuState {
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

        fun usageFor(key: String): Float {
            val now = curTimes[key] ?: return 0f
            val prev = prevCpuMap[key] ?: return 0f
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
        prevCpuMap = curTimes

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

    private fun parseMeminfo(text: String): RamState {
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

    private fun parseThermal(text: String): Pair<Int, List<ThermalSensor>> {
        val status = Regex("""Thermal Status:\s*(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0

        // Throttling-Limits (erster nicht-NaN-Schwellenwert aus mHotThrottlingThresholds)
        val limits = mutableMapOf<String, Float>()
        val threshRegex = Regex("""mName=([A-Za-z0-9_]+),\s*mHotThrottlingThresholds=\[([^\]]+)]""")
        for (m in threshRegex.findAll(text)) {
            val name = m.groupValues[1]
            val firstNum = m.groupValues[2].split(',')
                .mapNotNull { it.trim().toFloatOrNull() }
                .firstOrNull { !it.isNaN() }
            if (firstNum != null) limits[name] = firstNum
        }

        // Bevorzugt „Current temperatures from HAL:“ (aktuellere Echtzeitwerte)
        val halSection = text.substringAfter("Current temperatures from HAL:", "")
            .substringBefore("Current cooling devices", "")
        val source = if (halSection.contains("Temperature{")) halSection else text

        val tempRegex = Regex("""Temperature\{mValue=([-0-9.]+),\s*mType=\d+,\s*mName=([A-Za-z0-9_]+),\s*mStatus=(\d+)}""")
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

    private data class MemProcEntry(val pid: Int, val processName: String, var pssKb: Long, var rssKb: Long)

    private fun parseDumpsysMeminfoProcesses(text: String): List<MemProcEntry> {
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

    private fun parseTopCpu(text: String): Map<Int, Float> {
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

    private fun parseServices(text: String): List<ServiceInfo> {
        val list = mutableListOf<ServiceInfo>()
        var currentPkg = ""
        var currentComp = ""
        var currentClient = ""

        val srvRegex = Regex("""ServiceRecord\{[0-9a-f]+\s+u\d+\s+([^/]+)/([^\s}]+)(?:\s+c:([^\s}]+))?""")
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

    private fun parseWakeLocks(text: String): List<WakeLockInfo> {
        val list = mutableListOf<WakeLockInfo>()
        var inSuspend = false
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
                list.add(WakeLockInfo(name, trimmed, isSuspendBlocker = false))
            } else if (inSuspend && trimmed.contains("ref count=")) {
                val name = trimmed.substringBefore(":").trim()
                val detail = trimmed.substringAfter(":").trim()
                list.add(WakeLockInfo(name, detail, isSuspendBlocker = true))
            }
        }
        return list
    }
}
