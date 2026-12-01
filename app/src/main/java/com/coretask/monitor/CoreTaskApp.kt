package com.coretask.monitor

import android.app.Application
import com.coretask.monitor.adb.AdbManager
import com.coretask.monitor.adb.AdbPairingNotification
import com.coretask.monitor.data.DisabledComponentsStore
import com.coretask.monitor.data.LocalTelemetry
import com.coretask.monitor.data.ShellTelemetry

/**
 * App-weiter Container für langlebige ADB-Verbindung, Telemetrie und Persistenz.
 * Verhindert Verbindungsabbrüche bei Screen-Rotation, Split-Screen oder Activity-Recreation.
 */
class CoreTaskApp : Application() {

    lateinit var adbManager: AdbManager
        private set
    lateinit var localTelemetry: LocalTelemetry
        private set
    lateinit var shellTelemetry: ShellTelemetry
        private set
    lateinit var disabledComponentsStore: DisabledComponentsStore
        private set

    override fun onCreate() {
        super.onCreate()
        adbManager = AdbManager(applicationContext)
        localTelemetry = LocalTelemetry(applicationContext)
        shellTelemetry = ShellTelemetry(adbManager, localTelemetry)
        disabledComponentsStore = DisabledComponentsStore(applicationContext)
        AdbPairingNotification.ensureChannel(applicationContext)
    }
}
