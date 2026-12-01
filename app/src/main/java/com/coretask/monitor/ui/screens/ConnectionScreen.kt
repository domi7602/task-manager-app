package com.coretask.monitor.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coretask.monitor.CoreTaskUiState
import com.coretask.monitor.adb.AdbState
import com.coretask.monitor.ui.components.CoreCard
import com.coretask.monitor.ui.components.SectionHeader
import com.coretask.monitor.ui.components.StatusPill
import com.coretask.monitor.ui.theme.AppThemeMode
import com.coretask.monitor.ui.theme.CoreColors

private val QUICK_SHELL_COMMANDS = listOf(
    "id & Gerät" to "id && getprop ro.product.marketname && uname -r",
    "Eingefrorene Apps" to "pm list packages -d",
    "Akku-Details" to "dumpsys battery",
    "Top CPU" to "top -b -n 1 -m 15",
    "Thermal" to "dumpsys thermalservice | head -n 45",
    "Standby-Buckets" to "am get-standby-bucket"
)

/**
 * Windows 11 Fluent „ADB & Einstellungen“-Seite:
 * Notification-Pairing (Direct Reply), mDNS, TCP 5555 & aufgemotzte Shell-Konsole.
 */
@Composable
fun ConnectionScreen(
    state: CoreTaskUiState,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onAutoConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onStartNotificationPairing: () -> Unit,
    onManualPair: (Int, String) -> Unit,
    onConnectTls: (Int) -> Unit,
    onConnectTcp: (Int) -> Unit,
    onRunShell: (String) -> Unit,
    onClearShell: () -> Unit,
    onPostMessage: (String) -> Unit
) {
    val ctx = LocalContext.current

    var pairingPortText by rememberSaveable { mutableStateOf("") }
    var pairingCodeText by rememberSaveable { mutableStateOf("") }
    var tlsPortText by rememberSaveable {
        mutableStateOf(if (state.lastTlsPort > 0) state.lastTlsPort.toString() else "")
    }
    var tcpPortText by rememberSaveable { mutableStateOf(state.lastTcpPort.toString()) }
    var shellCmdText by rememberSaveable { mutableStateOf("id && getprop ro.product.marketname") }

    LaunchedEffect(state.mdnsConnectPort) {
        val p = state.mdnsConnectPort
        if (p != null && (tlsPortText.isBlank() || tlsPortText == state.lastTlsPort.toString())) {
            tlsPortText = p.toString()
        }
    }
    LaunchedEffect(state.mdnsPairingPort) {
        val p = state.mdnsPairingPort
        if (p != null && pairingPortText.isBlank()) {
            pairingPortText = p.toString()
        }
    }

    val (badgeText, badgeColor, statusDetail) = when (val st = state.adbState) {
        is AdbState.Disconnected -> Triple(
            "GETRENNT",
            CoreColors.Warn,
            "Basis-Modus aktiv. Verbinde per Kabellosem Debugging oder TCP für volle Prozess-, GPU-, CPU- und Thermal-Daten."
        )
        is AdbState.Connecting -> Triple("VERBINDET…", CoreColors.Accent, st.detail)
        is AdbState.WaitingAuth -> Triple("BESTÄTIGEN", CoreColors.Purple, st.detail)
        is AdbState.Connected -> Triple("VERBUNDEN", CoreColors.DiskGreen, "${st.mode} (${st.endpoint})\n${st.banner}")
        is AdbState.Error -> Triple("FEHLER", CoreColors.Danger, st.message)
    }

    val inputColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = CoreColors.Bg,
        unfocusedContainerColor = CoreColors.Bg,
        focusedBorderColor = CoreColors.Accent,
        unfocusedBorderColor = CoreColors.Border,
        focusedTextColor = CoreColors.TextPrimary,
        unfocusedTextColor = CoreColors.TextPrimary
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CoreColors.Bg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ADB & Einstellungen",
                color = CoreColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            StatusPill(badgeText, badgeColor)
        }
        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 0) Windows 11 App-Modus (Hell / Dunkel / Systemeinstellung)
            item(key = "app_theme") {
                CoreCard {
                    SectionHeader(
                        title = "App-Modus (Erscheinungsbild)",
                        icon = Icons.Rounded.Palette,
                        iconTint = CoreColors.Accent
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Wähle das Windows-11-Design direkt im Task-Manager (Mica Dark, Mica Light oder automatisch nach HyperOS).",
                        color = CoreColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val options = listOf(
                            Triple(AppThemeMode.DARK, "Dunkel", Icons.Rounded.DarkMode),
                            Triple(AppThemeMode.LIGHT, "Hell", Icons.Rounded.LightMode),
                            Triple(AppThemeMode.SYSTEM, "System", Icons.Rounded.BrightnessAuto)
                        )
                        options.forEach { (mode, label, icon) ->
                            val selected = state.themeMode == mode
                            OutlinedButton(
                                onClick = { onSelectThemeMode(mode) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(6.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (selected) CoreColors.Accent.copy(alpha = 0.16f) else CoreColors.SurfaceElevated,
                                    contentColor = if (selected) CoreColors.Accent else CoreColors.TextSecondary
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) CoreColors.Accent else CoreColors.Border
                                )
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            // 1) Status-Karte
            item(key = "status") {
                CoreCard {
                    SectionHeader(
                        title = "Eingebauter ADB-Client",
                        icon = Icons.Rounded.Link,
                        iconTint = badgeColor
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(statusDetail, color = CoreColors.TextSecondary, fontSize = 11.5.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onAutoConnect,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoreColors.Accent,
                                contentColor = CoreColors.OnAccent
                            )
                        ) {
                            Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Auto-Verbinden", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onDisconnect,
                            shape = RoundedCornerShape(6.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = CoreColors.SurfaceElevated,
                                contentColor = CoreColors.TextSecondary
                            ),
                            border = BorderStroke(1.dp, CoreColors.Border)
                        ) {
                            Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Trennen", fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            // 2) Wireless Debugging (Notification-Pairing + mDNS + Fallback)
            item(key = "wireless") {
                CoreCard {
                    SectionHeader(
                        title = "Kabelloses Debugging (ohne PC)",
                        icon = Icons.Rounded.WifiTethering,
                        iconTint = CoreColors.Accent
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Ohne Split-Screen: Tippe auf „Pairing per Benachrichtigung“, öffne „Gerät mit Kopplungscode koppeln“ und gib die 6 Ziffern direkt in der Benachrichtigung ein.",
                        color = CoreColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    val mdnsParts = buildList {
                        state.mdnsConnectPort?.let { add("Connect-Port: $it") }
                        state.mdnsPairingPort?.let { add("Pairing-Port: $it") }
                    }
                    Text(
                        text = if (mdnsParts.isEmpty()) "mDNS-Suche aktiv…" else "Erkannt → ${mdnsParts.joinToString(" · ")}",
                        color = CoreColors.Accent,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(8.dp))

                    Button(
                        onClick = onStartNotificationPairing,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CoreColors.Accent.copy(alpha = 0.2f),
                            contentColor = CoreColors.Accent
                        ),
                        border = BorderStroke(1.dp, CoreColors.Accent),
                        contentPadding = PaddingValues(vertical = 11.dp, horizontal = 12.dp)
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pairing per Benachrichtigung starten", fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    }

                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                                .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CoreColors.SurfaceElevated,
                            contentColor = CoreColors.TextPrimary
                        ),
                        border = BorderStroke(1.dp, CoreColors.Border)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Entwickleroptionen öffnen", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Manuelles Pairing / Verbinden", color = CoreColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = pairingPortText,
                            onValueChange = { pairingPortText = it.filter(Char::isDigit).take(5) },
                            placeholder = { Text("Port", fontSize = 12.sp, color = CoreColors.TextMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = inputColors,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = pairingCodeText,
                            onValueChange = { pairingCodeText = it.filter(Char::isDigit).take(6) },
                            placeholder = { Text("6-st. Code", fontSize = 12.sp, color = CoreColors.TextMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = inputColors,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val port = pairingPortText.toIntOrNull()
                                if (port == null || port !in 1..65535) {
                                    onPostMessage("Bitte gültigen Pairing-Port eingeben.")
                                } else {
                                    onManualPair(port, pairingCodeText.trim())
                                }
                            },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = CoreColors.SurfaceElevated,
                                contentColor = CoreColors.Purple
                            ),
                            border = BorderStroke(1.dp, CoreColors.Purple),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp)
                        ) {
                            Text("Koppeln", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = tlsPortText,
                            onValueChange = { tlsPortText = it.filter(Char::isDigit).take(5) },
                            placeholder = { Text("Connect-Port (TLS)", fontSize = 12.sp, color = CoreColors.TextMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = inputColors,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val port = tlsPortText.toIntOrNull()
                                if (port == null || port !in 1..65535) {
                                    onPostMessage("Bitte gültigen Connect-Port eingeben.")
                                } else {
                                    onConnectTls(port)
                                }
                            },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = CoreColors.SurfaceElevated,
                                contentColor = CoreColors.Accent
                            ),
                            border = BorderStroke(1.dp, CoreColors.Accent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                        ) {
                            Text("Verbinden", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 3) Direktes TCP-ADB
            item(key = "tcp") {
                CoreCard {
                    SectionHeader(title = "Direktes TCP-ADB (127.0.0.1:5555)")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Nach „adb tcpip 5555“ verbindet sich CoreTask direkt über localhost:5555.",
                        color = CoreColors.TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = tcpPortText,
                            onValueChange = { tcpPortText = it.filter(Char::isDigit).take(5) },
                            placeholder = { Text("5555", fontSize = 12.sp, color = CoreColors.TextMuted) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            colors = inputColors,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = {
                                val port = tcpPortText.toIntOrNull()
                                if (port == null || port !in 1..65535) {
                                    onPostMessage("Bitte gültigen TCP-Port (1–65535) eingeben.")
                                } else {
                                    onConnectTcp(port)
                                }
                            },
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = CoreColors.SurfaceElevated,
                                contentColor = CoreColors.Accent
                            ),
                            border = BorderStroke(1.dp, CoreColors.Accent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                        ) {
                            Text("TCP verbinden", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }
                }
            }

            // 4) Integrierte Shell-Konsole
            item(key = "shell") {
                CoreCard {
                    SectionHeader(
                        title = "Integrierte Shell-Konsole",
                        icon = Icons.Rounded.Terminal,
                        iconTint = CoreColors.Accent,
                        trailing = {
                            Row {
                                IconButton(
                                    onClick = {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("CoreTask Shell", state.shellOutput))
                                        onPostMessage("Shell-Ausgabe kopiert!")
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Kopieren", tint = CoreColors.Accent, modifier = Modifier.size(16.dp))
                                }
                                IconButton(
                                    onClick = onClearShell,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Leeren", tint = CoreColors.TextMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    )
                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QUICK_SHELL_COMMANDS.forEach { (label, cmd) ->
                            AssistChip(
                                onClick = {
                                    shellCmdText = cmd
                                    onRunShell(cmd)
                                },
                                label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium) },
                                colors = AssistChipDefaults.assistChipColors(
                                    containerColor = CoreColors.SurfaceElevated,
                                    labelColor = CoreColors.Accent
                                ),
                                border = BorderStroke(1.dp, CoreColors.Border)
                            )
                        }
                    }

                    if (state.shellHistory.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Verlauf:", color = CoreColors.TextMuted, fontSize = 10.sp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            state.shellHistory.forEach { histCmd ->
                                AssistChip(
                                    onClick = { shellCmdText = histCmd },
                                    label = {
                                        Text(
                                            text = histCmd.take(28) + if (histCmd.length > 28) "…" else "",
                                            fontSize = 10.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = CoreColors.Bg,
                                        labelColor = CoreColors.TextSecondary
                                    ),
                                    border = BorderStroke(1.dp, CoreColors.Border)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = shellCmdText,
                            onValueChange = { shellCmdText = it },
                            placeholder = { Text("z. B. id && uname -r", fontSize = 12.sp, color = CoreColors.TextMuted) },
                            singleLine = true,
                            colors = inputColors,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onRunShell(shellCmdText) },
                            enabled = !state.shellRunning,
                            shape = RoundedCornerShape(6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CoreColors.Accent,
                                contentColor = CoreColors.OnAccent
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Run", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = CoreColors.ShellBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, CoreColors.Border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 84.dp, max = 250.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = state.shellOutput,
                                color = CoreColors.ShellText,
                                fontSize = 11.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
