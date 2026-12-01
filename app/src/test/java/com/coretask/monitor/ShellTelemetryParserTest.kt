package com.coretask.monitor

import com.coretask.monitor.data.Formatters
import com.coretask.monitor.data.LocalTelemetry
import com.coretask.monitor.data.ShellTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ShellTelemetryParserTest {

    @Test
    fun parseGpu_adreno_calculatesPercentAndMhz() {
        val raw = """
            vendor=adreno
            busy=34500 100000
            cur=585000000
            max=903000000
            model=Adreno750v2
        """.trimIndent()

        val gpu = ShellTelemetry.parseGpu(raw)
        assertTrue(gpu.available)
        assertEquals(34.5f, gpu.usagePercent!!, 0.05f)
        assertEquals(585, gpu.curFreqMhz)
        assertEquals(903, gpu.maxFreqMhz)
        assertEquals("Adreno750v2", gpu.model)
    }

    @Test
    fun parseGpu_mali_parsesUtilizationAndFreq() {
        val raw = """
            vendor=mali
            util=62
            cur=750000000
            max=1100000000
        """.trimIndent()

        val gpu = ShellTelemetry.parseGpu(raw)
        assertTrue(gpu.available)
        assertEquals(62f, gpu.usagePercent!!, 0.01f)
        assertEquals(750, gpu.curFreqMhz)
        assertEquals(1100, gpu.maxFreqMhz)
        assertEquals("ARM Mali GPU", gpu.model)
    }

    @Test
    fun parseGpu_dumpsysFallback_parsesMemoryAndProcesses() {
        val raw = """
            vulkan=mali
            Stable Game Driver: com.mediatek.mt6899.gamedriver
            Memory snapshot for GPU 0:
            Global total: 531640320
            Proc 1273 total: 271806464
            Proc 1849 total: 64221184
        """.trimIndent()

        val gpu = ShellTelemetry.parseGpu(raw)
        assertTrue(gpu.available)
        assertNull(gpu.usagePercent)
        assertEquals(531640320L, gpu.memoryBytes)
        assertEquals(2, gpu.activeProcesses)
        assertTrue(gpu.model.contains("Mali"))
    }

    @Test
    fun parseGpu_emptyReturnsUnavailable() {
        assertFalse(ShellTelemetry.parseGpu("").available)
    }

    @Test
    fun parseMeminfo_extractsRamAndSwap() {
        val raw = """
            MemTotal:       12000000 kB
            MemFree:          500000 kB
            MemAvailable:    4000000 kB
            Cached:          2500000 kB
            SwapTotal:       6000000 kB
            SwapFree:        4500000 kB
        """.trimIndent()

        val ram = ShellTelemetry.parseMeminfo(raw)
        assertEquals(12_000_000L, ram.totalKb)
        assertEquals(8_000_000L, ram.usedKb)
        assertEquals(1_500_000L, ram.swapUsedKb)
        assertEquals(25f, ram.swapUsedPercent, 0.05f)
    }

    @Test
    fun parseThermal_extractsHalTemperaturesAndLimits() {
        val raw = """
            Thermal Status: 1
            mName=CPU, mHotThrottlingThresholds=[NaN, 55.0, 65.0]
            Current temperatures from HAL:
            Temperature{mValue=44.5, mType=0, mName=CPU, mStatus=0}
            Temperature{mValue=36.2, mType=2, mName=BATTERY, mStatus=0}
            Current cooling devices from HAL:
        """.trimIndent()

        val (status, sensors) = ShellTelemetry.parseThermal(raw)
        assertEquals(1, status)
        assertEquals(2, sensors.size)
        assertEquals("CPU", sensors[0].name)
        assertEquals(44.5f, sensors[0].tempC, 0.01f)
        assertEquals(55.0f, sensors[0].throttlingLimitC!!, 0.01f)
        assertEquals("BATTERY", sensors[1].name)
        assertNull(sensors[1].throttlingLimitC)
    }

    @Test
    fun parseProcessesAndTopCpu_mergesRssPssAndCpu() {
        val memRaw = """
            Total RSS by process:
                210,400K: com.example.app (pid 1234 / activities)
                 95,000K: com.android.systemui (pid 900)
            Total RSS by OOM adjustment:
            Total PSS by process:
                120,000K: com.example.app (pid 1234 / activities)
            Total PSS by OOM adjustment:
        """.trimIndent()

        val entries = ShellTelemetry.parseDumpsysMeminfoProcesses(memRaw)
        assertEquals(2, entries.size)
        assertEquals(1234, entries[0].pid)
        assertEquals(210_400L, entries[0].rssKb)
        assertEquals(120_000L, entries[0].pssKb)

        val topRaw = """
              PID %CPU ARGS
             1234 18.4 com.example.app
              900  2.1 com.android.systemui
        """.trimIndent()
        val cpu = ShellTelemetry.parseTopCpu(topRaw)
        assertEquals(18.4f, cpu[1234]!!, 0.01f)
        assertEquals(2.1f, cpu[900]!!, 0.01f)
    }

    @Test
    fun parseDisabledPackagesAndStandbyBuckets() {
        val pkgs = ShellTelemetry.parseDisabledPackageList(
            "package:com.bloat.one\npackage:com.example.frozen\n"
        )
        assertEquals(setOf("com.bloat.one", "com.example.frozen"), pkgs)
        assertEquals("Active", ShellTelemetry.parseStandbyBucket("10"))
        assertEquals("Restricted", ShellTelemetry.parseStandbyBucket("45"))
        assertEquals("Working Set", ShellTelemetry.parseStandbyBucket("20"))
    }

    @Test
    fun parseServicesAndWakeLocks() {
        val srvRaw = """
              * ServiceRecord{a1b2c3 u0 com.example.chat/.SyncService c:com.example.client}
                app=ProcessRecord{d4e5f6 4321:com.example.chat/u0a200}
        """.trimIndent()
        val services = ShellTelemetry.parseServices(srvRaw)
        assertEquals(1, services.size)
        assertEquals("com.example.chat", services[0].packageName)
        assertEquals(".SyncService", services[0].componentShort)
        assertEquals(4321, services[0].pid)
        assertEquals("com.example.client", services[0].clientPackage)
        assertEquals("com.example.chat/com.example.chat.SyncService", services[0].fullComponent)

        val wlRaw = """
            Wake Locks: size=1
              PARTIAL_WAKE_LOCK 'SyncLock' ACQ=-2m (uid=10200 pid=4321 pkg=com.example.chat)
            Suspend Blockers: size=1
              PowerManagerService.WakeLocks: ref count=1
            Display Power: state=ON
        """.trimIndent()
        val wls = ShellTelemetry.parseWakeLocks(wlRaw)
        assertEquals(2, wls.size)
        assertFalse(wls[0].isSuspendBlocker)
        assertEquals("com.example.chat", wls[0].packageName)
        assertTrue(wls[1].isSuspendBlocker)
    }

    @Test
    fun sanitizeAndProtectionRules_blockInjectionAndProtectCoreProcesses() {
        assertEquals("com.example.app", ShellTelemetry.sanitizePkg("com.example.app:remote"))
        assertNull(ShellTelemetry.sanitizePkg("com.example.app; rm -rf /"))
        assertEquals(
            "com.example.app/com.example.app.MyService",
            ShellTelemetry.sanitizeComponent("com.example.app", ".MyService")
        )
        assertEquals(
            "ai.x.grok/org.chromium.content.app.SandboxedProcessService0",
            ShellTelemetry.sanitizeComponent("ai.x.grok", "org.chromium.content.app.SandboxedProcessService0:0")
        )
        assertNull(ShellTelemetry.sanitizeComponent("com.example.app", ".Svc && id"))

        assertTrue(LocalTelemetry.isHardLockedProcess("com.android.systemui"))
        assertTrue(LocalTelemetry.isHardLockedProcess("system_server"))
        assertTrue(LocalTelemetry.isHardLockedProcess("com.coretask.monitor"))
        assertFalse(LocalTelemetry.isHardLockedProcess("com.xiaomi.mipicks"))
        assertFalse(LocalTelemetry.isHardLockedProcess("com.example.userapp"))
    }

    @Test
    fun formatSpeed_scalesBytesKbMb() {
        assertEquals("512 B/s", Formatters.formatSpeed(512))
        assertEquals("2.0 KB/s", Formatters.formatSpeed(2048))
        assertEquals("1.50 MB/s", Formatters.formatSpeed((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun formatters_areIndependentOfDefaultLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("2.0 KB/s", Formatters.formatSpeed(2048))
            assertEquals("1.50 GB", Formatters.formatKb((1.5 * 1024 * 1024).toLong()))
            assertEquals("2.45 GHz", Formatters.formatFreqKHz(2_450_000L))
        } finally {
            Locale.setDefault(prev)
        }
    }
}
