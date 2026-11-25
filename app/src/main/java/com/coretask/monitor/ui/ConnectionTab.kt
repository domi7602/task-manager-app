package com.coretask.monitor.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.coretask.monitor.adb.AdbManager
import com.coretask.monitor.adb.AdbState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Eingebauter ADB-Client-Tab: komplett ohne Shizuku!
 * Unterstützt Android Wireless Debugging (mDNS + SPAKE2/TLS 1.3 Pairing),
 * lokales TCP-ADB (127.0.0.1:5555) und eine eingebaute Mini-Shell.
 */
class ConnectionTab(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val adb: AdbManager,
    private val onRunShell: suspend (String) -> String,
    private val onConnected: () -> Unit
) {
    val rootView: ScrollView

    private val statusBadge: TextView
    private val statusDetail: TextView
    private val mdnsStatusView: TextView
    private val pairingPortInput: EditText
    private val pairingCodeInput: EditText
    private val tlsPortInput: EditText
    private val tcpPortInput: EditText
    private val shellInput: EditText
    private val shellOutput: TextView

    init {
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = CoreTheme.dp(ctx, 14)
            setPadding(p, CoreTheme.dp(ctx, 8), p, CoreTheme.dp(ctx, 24))
        }

        // 1) Status-Karte
        val statusCard = CoreTheme.card(ctx, 14)
        val top = CoreTheme.row(ctx)
        top.addView(CoreTheme.sectionTitle(ctx, "Eingebauter ADB-Client").apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        statusBadge = CoreTheme.pillBadge(ctx, "GETRENNT", CoreTheme.WARN)
        top.addView(statusBadge)
        statusCard.addView(top)
        statusCard.addView(CoreTheme.spacer(ctx, 6))
        statusDetail = CoreTheme.label(
            ctx,
            "Läuft eigenständig ohne Shizuku & ohne Root. Verbinde dich per Kabellosem Debugging oder TCP.",
            sizeSp = 12f,
            color = CoreTheme.TEXT_SECONDARY
        )
        statusCard.addView(statusDetail)
        statusCard.addView(CoreTheme.spacer(ctx, 10))
        val statusActions = CoreTheme.row(ctx)
        statusActions.addView(CoreTheme.actionButton(ctx, "Auto-Verbinden", Color.parseColor("#0D3326"), CoreTheme.ACCENT, CoreTheme.ACCENT) {
            scope.launch {
                val ok = adb.tryAutoConnect()
                if (ok) onConnected()
                else Toast.makeText(ctx, "Kein aktiver lokaler ADB-Port gefunden.", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
        })
        statusActions.addView(CoreTheme.actionButton(ctx, "Trennen", CoreTheme.SURFACE_ELEVATED, CoreTheme.TEXT_SECONDARY) {
            adb.disconnect()
        })
        statusCard.addView(statusActions)
        content.addView(statusCard)

        // 2) Wireless Debugging (ohne PC — SPAKE2 + TLS 1.3)
        val wifiCard = CoreTheme.card(ctx, 14)
        wifiCard.addView(CoreTheme.sectionTitle(ctx, "Kabelloses Debugging (ohne PC)"))
        wifiCard.addView(CoreTheme.spacer(ctx, 6))
        wifiCard.addView(CoreTheme.label(
            ctx,
            "1. Entwickleroptionen im Split-Screen öffnen → „Kabelloses Debugging“ einschalten.\n2. Einmalig „Gerät über Kopplungscode koppeln“ antippen, Port & 6-stelligen Code unten eingeben.\n3. Danach einfach auf „Wireless verbinden“ tippen.",
            sizeSp = 11.5f,
            color = CoreTheme.TEXT_SECONDARY
        ))
        wifiCard.addView(CoreTheme.spacer(ctx, 8))
        mdnsStatusView = CoreTheme.label(ctx, "mDNS-Suche aktiv…", sizeSp = 11.5f, color = CoreTheme.CYAN, mono = true)
        wifiCard.addView(mdnsStatusView)
        wifiCard.addView(CoreTheme.spacer(ctx, 8))

        wifiCard.addView(CoreTheme.actionButton(ctx, "Entwickleroptionen öffnen", CoreTheme.SURFACE_ELEVATED, CoreTheme.CYAN, CoreTheme.CYAN) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        wifiCard.addView(CoreTheme.spacer(ctx, 10))

        // Pairing-Zeile
        val pairRow = CoreTheme.row(ctx)
        pairingPortInput = CoreTheme.darkInput(ctx, "Pairing-Port", InputType.TYPE_CLASS_NUMBER).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 6)
            }
        }
        pairingCodeInput = CoreTheme.darkInput(ctx, "6-st. Code", InputType.TYPE_CLASS_NUMBER).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 6)
            }
        }
        val pairBtn = CoreTheme.actionButton(ctx, "Koppeln", Color.parseColor("#1E1B4B"), CoreTheme.PURPLE, CoreTheme.PURPLE) {
            val port = pairingPortInput.text.toString().toIntOrNull()
            val code = pairingCodeInput.text.toString().trim()
            if (port == null || port !in 1..65535) {
                Toast.makeText(ctx, "Bitte gültigen Pairing-Port eingeben.", Toast.LENGTH_SHORT).show()
                return@actionButton
            }
            scope.launch {
                val res = adb.pairWireless("127.0.0.1", port, code)
                res.onSuccess { guid ->
                    Toast.makeText(ctx, "Gekoppelt! ($guid) Verbinde…", Toast.LENGTH_LONG).show()
                    val connectPort = tlsPortInput.text.toString().toIntOrNull() ?: adb.discoveredConnectPort.value
                    if (connectPort != null && connectPort > 0) {
                        if (adb.connectTls("127.0.0.1", connectPort)) onConnected()
                    }
                }.onFailure { err ->
                    Toast.makeText(ctx, err.message ?: "Kopplung fehlgeschlagen", Toast.LENGTH_LONG).show()
                }
            }
        }
        pairRow.addView(pairingPortInput)
        pairRow.addView(pairingCodeInput)
        pairRow.addView(pairBtn)
        wifiCard.addView(pairRow)
        wifiCard.addView(CoreTheme.spacer(ctx, 8))

        // Connect-Zeile (TLS)
        val tlsRow = CoreTheme.row(ctx)
        tlsPortInput = CoreTheme.darkInput(ctx, "Connect-Port (TLS)", InputType.TYPE_CLASS_NUMBER).apply {
            if (adb.lastTlsPort > 0) setText(adb.lastTlsPort.toString())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
        }
        val tlsBtn = CoreTheme.actionButton(ctx, "Wireless verbinden", Color.parseColor("#0D3326"), CoreTheme.ACCENT, CoreTheme.ACCENT) {
            val port = tlsPortInput.text.toString().toIntOrNull()
            if (port == null || port !in 1..65535) {
                Toast.makeText(ctx, "Bitte gültigen Connect-Port eingeben.", Toast.LENGTH_SHORT).show()
                return@actionButton
            }
            scope.launch {
                if (adb.connectTls("127.0.0.1", port)) onConnected()
            }
        }
        tlsRow.addView(tlsPortInput)
        tlsRow.addView(tlsBtn)
        wifiCard.addView(tlsRow)
        content.addView(wifiCard)

        // 3) Lokales TCP-ADB (127.0.0.1:5555)
        val tcpCard = CoreTheme.card(ctx, 14)
        tcpCard.addView(CoreTheme.sectionTitle(ctx, "Direktes TCP-ADB (127.0.0.1:5555)"))
        tcpCard.addView(CoreTheme.spacer(ctx, 5))
        tcpCard.addView(CoreTheme.label(
            ctx,
            "Wenn am PC einmal „adb tcpip 5555“ ausgeführt wurde, verbindet sich CoreTask bis zum Neustart direkt über localhost:5555.",
            sizeSp = 11.5f,
            color = CoreTheme.TEXT_SECONDARY
        ))
        tcpCard.addView(CoreTheme.spacer(ctx, 8))
        val tcpRow = CoreTheme.row(ctx)
        tcpPortInput = CoreTheme.darkInput(ctx, "5555", InputType.TYPE_CLASS_NUMBER).apply {
            setText(adb.lastTcpPort.toString())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
        }
        val tcpBtn = CoreTheme.actionButton(ctx, "TCP verbinden", CoreTheme.SURFACE_ELEVATED, CoreTheme.ACCENT, CoreTheme.ACCENT) {
            val port = tcpPortInput.text.toString().toIntOrNull() ?: 5555
            scope.launch {
                if (adb.connectTcp("127.0.0.1", port)) onConnected()
            }
        }
        tcpRow.addView(tcpPortInput)
        tcpRow.addView(tcpBtn)
        tcpCard.addView(tcpRow)
        content.addView(tcpCard)

        // 4) Mini-Shell zum direkten Testen
        val shellCard = CoreTheme.card(ctx, 14)
        shellCard.addView(CoreTheme.sectionTitle(ctx, "Integrierte Shell-Konsole"))
        shellCard.addView(CoreTheme.spacer(ctx, 8))
        val shellRow = CoreTheme.row(ctx)
        shellInput = CoreTheme.darkInput(ctx, "z. B. id && uname -r", InputType.TYPE_CLASS_TEXT).apply {
            setText("id && getprop ro.product.marketname")
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = CoreTheme.dp(ctx, 8)
            }
        }
        val runBtn = CoreTheme.actionButton(ctx, "Run", CoreTheme.SURFACE_ELEVATED, CoreTheme.CYAN, CoreTheme.CYAN) {
            val cmd = shellInput.text.toString().trim()
            if (cmd.isEmpty()) return@actionButton
            shellOutput.text = "Führe aus…"
            scope.launch {
                shellOutput.text = onRunShell(cmd).trim().ifEmpty { "(leere Ausgabe)" }
            }
        }
        shellRow.addView(shellInput)
        shellRow.addView(runBtn)
        shellCard.addView(shellRow)
        shellCard.addView(CoreTheme.spacer(ctx, 8))
        shellOutput = CoreTheme.label(ctx, "Bereit.", sizeSp = 11.5f, color = CoreTheme.ACCENT, mono = true).apply {
            background = CoreTheme.roundedBg(ctx, CoreTheme.BG, radiusDp = 8, strokeColor = CoreTheme.BORDER)
            val p = CoreTheme.dp(ctx, 10)
            setPadding(p, p, p, p)
        }
        shellCard.addView(shellOutput)
        content.addView(shellCard)

        rootView = ScrollView(ctx).apply {
            setBackgroundColor(CoreTheme.BG)
            addView(content)
        }
    }

    fun updateState(state: AdbState) {
        val (badge, color, detail) = when (state) {
            is AdbState.Disconnected -> Triple("GETRENNT", CoreTheme.WARN, "Basis-Modus aktiv. Verbinde per Wireless Debugging oder TCP für volle Prozess-, CPU- und Thermal-Daten.")
            is AdbState.Connecting -> Triple("VERBINDET…", CoreTheme.CYAN, state.detail)
            is AdbState.WaitingAuth -> Triple("BESTÄTIGEN", CoreTheme.PURPLE, state.detail)
            is AdbState.Connected -> Triple("VERBUNDEN", CoreTheme.ACCENT, "${state.mode} (${state.endpoint})\n${state.banner}")
            is AdbState.Error -> Triple("FEHLER", CoreTheme.DANGER, state.message)
        }
        statusBadge.text = badge
        statusBadge.setTextColor(color)
        statusBadge.background = CoreTheme.roundedBg(
            ctx,
            Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)),
            radiusDp = 20,
            strokeColor = color
        )
        statusDetail.text = detail
    }

    fun updateMdns(connectPort: Int?, pairingPort: Int?) {
        val parts = mutableListOf<String>()
        if (connectPort != null) {
            parts.add("Connect-Port: $connectPort")
            if (tlsPortInput.text.isNullOrBlank()) tlsPortInput.setText(connectPort.toString())
        }
        if (pairingPort != null) {
            parts.add("Pairing-Port: $pairingPort")
            if (pairingPortInput.text.isNullOrBlank()) pairingPortInput.setText(pairingPort.toString())
        }
        mdnsStatusView.text = if (parts.isEmpty()) {
            "mDNS-Suche aktiv (Kabelloses Debugging einschalten)…"
        } else {
            "Erkannt → " + parts.joinToString(" · ")
        }
    }
}
