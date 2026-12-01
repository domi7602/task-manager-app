package com.coretask.monitor.ui.screens

import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coretask.monitor.CoreTaskUiState
import com.coretask.monitor.adb.AdbState
import com.coretask.monitor.data.ProcessInfo
import com.coretask.monitor.data.ProtectionLevel
import com.coretask.monitor.ui.components.AsyncAppIcon
import com.coretask.monitor.ui.components.StatusPill
import com.coretask.monitor.ui.components.SystemWarnConfirmDialog
import com.coretask.monitor.ui.components.Win11ToolbarButton
import com.coretask.monitor.ui.theme.CoreColors

/**
 * Windows 11 Task-Manager „Autostart-Apps“-Ansicht (Screenshot 4):
 * Zeigt alle installierten & eingefrorenen Apps tabellarisch (Name | Status | Typ)
 * mit Aktivieren / Deaktivieren / Effizienzmodus / Eigenschaften in der Top-Toolbar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun StartupAppsScreen(
    state: CoreTaskUiState,
    onRefresh: () -> Unit,
    onToggleSystem: () -> Unit,
    onToggleOnlyDisabled: () -> Unit,
    onOpenRunNewTask: () -> Unit,
    loadIcon: suspend (String) -> Drawable?,
    onSetDisabled: (String, Boolean) -> Unit,
    onRestrictBg: (String, Boolean) -> Unit
) {
    val ctx = LocalContext.current
    var selectedPkg by remember { mutableStateOf<String?>(null) }
    var pendingConfirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var pendingTarget by remember { mutableStateOf("") }

    val disabledCount = remember(state.managedApps) { state.managedApps.count { it.isDisabled } }

    val filtered = remember(state.managedApps, state.globalSearch, state.onlyDisabledInStartup) {
        val q = state.globalSearch.trim().lowercase()
        state.managedApps.filter { app ->
            val matchDisabled = !state.onlyDisabledInStartup || app.isDisabled
            val matchSearch = q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
            matchDisabled && matchSearch
        }
    }

    val selectedApp = remember(selectedPkg, filtered) {
        filtered.firstOrNull { it.packageName == selectedPkg }
    }

    val adbReady = state.adbState is AdbState.Connected
    val canEnable = selectedApp != null && adbReady && selectedApp.isDisabled
    val canDisable = selectedApp != null && adbReady && !selectedApp.isDisabled &&
        selectedApp.protectionLevel != ProtectionLevel.HARD_LOCKED
    val canEfficiency = selectedApp != null && adbReady && !selectedApp.isDisabled &&
        selectedApp.protectionLevel != ProtectionLevel.HARD_LOCKED

    fun openProperties(pkg: String) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
            })
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CoreColors.Bg)
    ) {
        // Win11 Header + Toolbar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Autostart-Apps",
                    color = CoreColors.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = "${filtered.size} Apps · $disabledCount deaktiviert",
                    color = CoreColors.TextMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(Modifier.height(8.dp))

            // Win11 Command Bar (Screenshot 4: Aktivieren, Deaktivieren, Eigenschaften + Neuen Task)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Win11ToolbarButton(
                    text = "Aktivieren",
                    icon = Icons.Rounded.Check,
                    enabled = canEnable,
                    tint = CoreColors.DiskGreen,
                    onClick = {
                        val app = selectedApp ?: return@Win11ToolbarButton
                        onSetDisabled(app.packageName, false)
                    }
                )
                Win11ToolbarButton(
                    text = "Deaktivieren",
                    icon = Icons.Rounded.Block,
                    enabled = canDisable,
                    tint = CoreColors.Purple,
                    onClick = {
                        val app = selectedApp ?: return@Win11ToolbarButton
                        if (app.protectionLevel == ProtectionLevel.SYSTEM_WARN) {
                            pendingTarget = app.packageName
                            pendingConfirm = Triple(
                                "System-App deaktivieren?",
                                "Friert ${app.label} (${app.packageName}) komplett für Benutzer 0 ein."
                            ) { onSetDisabled(app.packageName, true) }
                        } else {
                            onSetDisabled(app.packageName, true)
                        }
                    }
                )
                Win11ToolbarButton(
                    text = "Effizienzmodus",
                    icon = Icons.Rounded.Eco,
                    enabled = canEfficiency,
                    tint = CoreColors.Warn,
                    onClick = {
                        val app = selectedApp ?: return@Win11ToolbarButton
                        if (app.protectionLevel == ProtectionLevel.SYSTEM_WARN) {
                            pendingTarget = app.packageName
                            pendingConfirm = Triple(
                                "Effizienzmodus aktivieren?",
                                "Schränkt Hintergrund-Aktivität von ${app.label} ein."
                            ) { onRestrictBg(app.packageName, true) }
                        } else {
                            onRestrictBg(app.packageName, true)
                        }
                    }
                )
                Win11ToolbarButton(
                    text = "Eigenschaften",
                    icon = Icons.Rounded.Info,
                    enabled = selectedApp != null,
                    tint = CoreColors.Accent,
                    onClick = { selectedApp?.let { openProperties(it.packageName) } }
                )
                Win11ToolbarButton(
                    text = "Neuen Task",
                    icon = Icons.Rounded.AddBox,
                    enabled = true,
                    onClick = onOpenRunNewTask
                )
                Win11ToolbarButton(
                    text = "Aktual.",
                    icon = Icons.Rounded.Refresh,
                    enabled = true,
                    onClick = onRefresh
                )
            }

            Spacer(Modifier.height(8.dp))

            // Filter-Pills (Deaktiviert / + System)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    text = "Deaktiviert ($disabledCount)",
                    accentColor = if (state.onlyDisabledInStartup) CoreColors.Purple else CoreColors.TextMuted,
                    onClick = onToggleOnlyDisabled
                )
                StatusPill(
                    text = if (state.showSystemInStartup) "System: An" else "+ System-Apps",
                    accentColor = if (state.showSystemInStartup) CoreColors.Accent else CoreColors.TextMuted,
                    onClick = onToggleSystem
                )
                if (!adbReady) {
                    Text(
                        text = "ADB nötig zum Ändern",
                        color = CoreColors.Warn,
                        fontSize = 10.5.sp
                    )
                }
            }
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        // Win11 Tabellenkopf (Name | Status | Typ)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(CoreColors.HeaderRowBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Name", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.weight(1f))
            Text("Status", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(82.dp))
            Text("Typ", color = CoreColors.TextSecondary, fontSize = 11.5.sp, modifier = Modifier.width(56.dp))
        }

        HorizontalDivider(thickness = 1.dp, color = CoreColors.Border)

        PullToRefreshBox(
            isRefreshing = state.isStartupRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Keine passenden Apps gefunden.", color = CoreColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(
                        items = filtered,
                        key = { it.packageName }
                    ) { app ->
                        val selected = selectedPkg == app.packageName
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .background(if (selected) CoreColors.SurfaceSelected else CoreColors.Bg)
                                .combinedClickable(
                                    onClick = {
                                        selectedPkg = if (selected) null else app.packageName
                                    },
                                    onLongClick = { openProperties(app.packageName) }
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .fillMaxHeight()
                                    .background(if (selected) CoreColors.Accent else Color.Transparent)
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AsyncAppIcon(packageName = app.packageName, loader = loadIcon, size = 22.dp)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.label,
                                        color = if (app.isDisabled) CoreColors.TextSecondary else CoreColors.TextPrimary,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        color = CoreColors.TextMuted,
                                        fontSize = 9.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = if (app.isDisabled) "Deaktiviert" else "Aktiviert",
                                color = if (app.isDisabled) CoreColors.Purple else CoreColors.TextPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = if (app.isDisabled) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.width(82.dp)
                            )
                            Row(
                                modifier = Modifier.width(56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                when (app.protectionLevel) {
                                    ProtectionLevel.HARD_LOCKED -> {
                                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = CoreColors.Warn, modifier = Modifier.size(12.dp))
                                        Spacer(Modifier.width(2.dp))
                                        Text("Kern", color = CoreColors.Warn, fontSize = 10.5.sp)
                                    }
                                    ProtectionLevel.SYSTEM_WARN -> Text("System", color = CoreColors.TextMuted, fontSize = 10.5.sp)
                                    ProtectionLevel.NONE -> Text("App", color = CoreColors.TextSecondary, fontSize = 10.5.sp)
                                }
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp, color = CoreColors.RowDivider)
                    }
                }
            }
        }
    }

    pendingConfirm?.let { (title, desc, action) ->
        SystemWarnConfirmDialog(
            title = title,
            targetName = pendingTarget,
            actionDescription = desc,
            onConfirm = {
                action()
                pendingConfirm = null
            },
            onDismiss = { pendingConfirm = null }
        )
    }
}
