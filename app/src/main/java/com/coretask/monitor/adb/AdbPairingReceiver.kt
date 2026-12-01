package com.coretask.monitor.adb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import com.coretask.monitor.CoreTaskApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Empfängt den 6-stelligen Kopplungscode aus der Direct-Reply-Benachrichtigung,
 * koppelt via SPAKE2/TLS 1.3 und verbindet anschließend automatisch mit dem lokalen ADB-Port.
 */
class AdbPairingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AdbPairingNotification.ACTION_PAIR_DISMISSED) {
            AdbPairingNotification.isPairingActive = false
            val app = context.applicationContext as? CoreTaskApp ?: return
            if (!app.adbManager.isAppForeground) {
                app.adbManager.stopMdns()
            }
            return
        }
        if (intent.action != AdbPairingNotification.ACTION_PAIR_REPLY) return
        val rawCode = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(AdbPairingNotification.KEY_PAIRING_CODE)
            ?.toString()
            ?.filter { it.isDigit() }
            .orEmpty()

        val app = context.applicationContext as? CoreTaskApp ?: return
        val adb = app.adbManager

        if (rawCode.length != 6) {
            AdbPairingNotification.showPairingPrompt(
                context,
                adb.discoveredPairingPort.value,
                errorNote = "Bitte genau 6 Ziffern eingeben (erhalten: ${rawCode.length})."
            )
            return
        }

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                adb.startMdns()
                AdbPairingNotification.showPairingProgress(context, "Suche Pairing-Port & starte SPAKE2…")

                // Kurz warten, falls mDNS den Pairing-Port gerade erst auflöst
                var pairingPort = adb.discoveredPairingPort.value
                var waited = 0
                while (pairingPort == null && waited < 2500) {
                    delay(200)
                    waited += 200
                    pairingPort = adb.discoveredPairingPort.value
                }

                if (pairingPort == null) {
                    AdbPairingNotification.showPairingPrompt(
                        context,
                        null,
                        errorNote = "Kein Pairing-Port per mDNS gefunden — ist der Kopplungscode-Dialog noch offen?"
                    )
                    return@launch
                }

                val pairRes = adb.pairWireless("127.0.0.1", pairingPort, rawCode)
                pairRes.onSuccess { guid ->
                    AdbPairingNotification.showPairingProgress(context, "Gekoppelt ($guid) — verbinde TLS…")
                    var connectPort = adb.discoveredConnectPort.value ?: adb.lastTlsPort.takeIf { it > 0 }
                    var cWait = 0
                    while (connectPort == null && cWait < 3000) {
                        delay(250)
                        cWait += 250
                        connectPort = adb.discoveredConnectPort.value
                    }
                    val connected = if (connectPort != null) {
                        adb.connectTls("127.0.0.1", connectPort)
                    } else {
                        adb.tryAutoConnect()
                    }
                    val msg = if (connected) {
                        "Wireless ADB live verbunden! Tippe zum Öffnen von CoreTask."
                    } else {
                        "Gekoppelt ($guid). Tippe in CoreTask auf „Auto-Verbinden“."
                    }
                    AdbPairingNotification.showPairingSuccess(context, msg)
                }.onFailure { err ->
                    AdbPairingNotification.showPairingPrompt(
                        context,
                        adb.discoveredPairingPort.value,
                        errorNote = err.message ?: "Kopplung fehlgeschlagen — bitte Code prüfen."
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
}
