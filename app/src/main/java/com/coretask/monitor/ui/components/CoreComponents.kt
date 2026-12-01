package com.coretask.monitor.ui.components

import android.graphics.drawable.Drawable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.coretask.monitor.ui.theme.CoreColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun CoreCard(
    modifier: Modifier = Modifier,
    padding: Dp = 12.dp,
    borderColor: Color = CoreColors.Border,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = CoreColors.Surface,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(padding),
            content = content
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = CoreColors.Accent,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = title,
            color = CoreColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.16f))
            .border(1.dp, accentColor.copy(alpha = 0.7f), shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = accentColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/**
 * Kompakter Windows-11-Toolbar-Button (wie „Task beenden“, „Effizienzmodus“, „Aktivieren“, „Deaktivieren“).
 */
@Composable
fun Win11ToolbarButton(
    text: String,
    icon: ImageVector,
    enabled: Boolean = true,
    tint: Color = CoreColors.TextPrimary,
    onClick: () -> Unit
) {
    val fg = if (enabled) tint else CoreColors.TextMuted.copy(alpha = 0.55f)
    val bg = if (enabled) CoreColors.SurfaceElevated else Color.Transparent
    val border = if (enabled) CoreColors.Border else Color.Transparent

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(5.dp))
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = text, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(
            text = text,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

/**
 * Authentischer Windows 11 Task-Manager 60-Sekunden-Kästchengitter-Graph.
 */
@Composable
fun Win11GridChart(
    samples: List<Float>,
    lineColor: Color,
    topLeftLabel: String,
    topRightLabel: String,
    modifier: Modifier = Modifier,
    maxValue: Float = 100f,
    maxSamples: Int = 60,
    chartHeight: Dp = 155.dp
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(topLeftLabel, color = CoreColors.TextSecondary, fontSize = 11.sp)
            Text(topRightLabel, color = CoreColors.TextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(4.dp))
        val gridColor = CoreColors.GridLine
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .background(CoreColors.ChartBg)
                .border(1.dp, lineColor.copy(alpha = 0.55f))
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                // Win11-Kästchengitter (10 Spalten x 4 Zeilen)
                val gridStroke = 0.8.dp.toPx()
                val cols = 10
                val rows = 4
                for (c in 1 until cols) {
                    val x = w * (c.toFloat() / cols)
                    drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = gridStroke)
                }
                for (r in 1 until rows) {
                    val y = h * (r.toFloat() / rows)
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = gridStroke)
                }

                if (samples.size < 2) return@Canvas

                val effectiveMax = maxValue.coerceAtLeast(1f)
                val stepX = w / (maxSamples - 1).coerceAtLeast(1)
                val startOffset = (maxSamples - samples.size).coerceAtLeast(0) * stepX

                val linePath = Path()
                val fillPath = Path()
                samples.forEachIndexed { idx, v ->
                    val x = startOffset + idx * stepX
                    val norm = (v / effectiveMax).coerceIn(0f, 1f)
                    val y = h * (1f - norm)
                    if (idx == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (idx == samples.lastIndex) {
                        fillPath.lineTo(x, h)
                        fillPath.close()
                    }
                }

                drawPath(fillPath, color = lineColor.copy(alpha = 0.22f))
                drawPath(
                    linePath,
                    color = lineColor,
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Butt, join = StrokeJoin.Miter)
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("60 Sekunden", color = CoreColors.TextMuted, fontSize = 10.sp)
            Text("0", color = CoreColors.TextMuted, fontSize = 10.sp)
        }
    }
}

/**
 * Kompaktes Vorschau-Sparkline-Kästchen wie in der Win11-Leistungs-Seitenleiste (Screenshot 2).
 */
@Composable
fun Win11MiniSparkline(
    samples: List<Float>,
    lineColor: Color,
    maxValue: Float = 100f,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(width = 48.dp, height = 34.dp)
            .background(CoreColors.ChartBg)
            .border(1.dp, lineColor.copy(alpha = 0.6f))
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (samples.size < 2 || w <= 0f || h <= 0f) return@Canvas
            val maxSamples = 35
            val slice = samples.takeLast(maxSamples)
            val effectiveMax = maxValue.coerceAtLeast(1f)
            val stepX = w / (maxSamples - 1).coerceAtLeast(1)
            val startOffset = (maxSamples - slice.size).coerceAtLeast(0) * stepX
            val linePath = Path()
            val fillPath = Path()
            slice.forEachIndexed { idx, v ->
                val x = startOffset + idx * stepX
                val y = h * (1f - (v / effectiveMax).coerceIn(0f, 1f))
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                if (idx == slice.lastIndex) {
                    fillPath.lineTo(x, h)
                    fillPath.close()
                }
            }
            drawPath(fillPath, color = lineColor.copy(alpha = 0.25f))
            drawPath(linePath, color = lineColor, style = Stroke(width = 1.2.dp.toPx()))
        }
    }
}

/**
 * Authentische Windows-11 „Speicherzusammensetzung“-Leiste (In Verwendung | ZRAM | Cache | Frei).
 */
@Composable
fun Win11MemoryCompositionBar(
    usedRatio: Float,
    cachedRatio: Float,
    modifier: Modifier = Modifier
) {
    val used = usedRatio.coerceIn(0f, 1f)
    val cached = cachedRatio.coerceIn(0f, (1f - used).coerceAtLeast(0f))

    val ramBlue = CoreColors.RamBlue
    val accent = CoreColors.Accent
    Column(modifier = modifier.fillMaxWidth()) {
        Text("Speicherzusammensetzung", color = CoreColors.TextSecondary, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(CoreColors.ChartBg)
                .border(1.dp, ramBlue.copy(alpha = 0.65f))
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val usedW = w * used
                val cachedW = w * cached
                if (usedW > 0f) {
                    drawRect(color = ramBlue.copy(alpha = 0.30f), topLeft = Offset.Zero, size = Size(usedW, h))
                    drawLine(ramBlue, Offset(usedW, 0f), Offset(usedW, h), strokeWidth = 1.5.dp.toPx())
                }
                if (cachedW > 0f) {
                    drawRect(color = accent.copy(alpha = 0.16f), topLeft = Offset(usedW, 0f), size = Size(cachedW, h))
                    drawLine(ramBlue.copy(alpha = 0.55f), Offset(usedW + cachedW, 0f), Offset(usedW + cachedW, h), strokeWidth = 1.dp.toPx())
                }
            }
        }
    }
}

@Composable
fun AnimatedMeterBar(
    percent: Float,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp
) {
    val animated by animateFloatAsState(
        targetValue = percent.coerceIn(0f, 100f) / 100f,
        animationSpec = tween(durationMillis = 260),
        label = "meter"
    )
    val trackColor = CoreColors.Track
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val radius = size.height / 2f
        drawRoundRect(
            color = trackColor,
            cornerRadius = CornerRadius(radius, radius)
        )
        val fillW = (size.width * animated).coerceAtLeast(if (animated > 0.005f) size.height else 0f)
        if (fillW > 0f) {
            drawRoundRect(
                color = color,
                size = Size(fillW.coerceAtMost(size.width), size.height),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

@Composable
fun AsyncAppIcon(
    packageName: String,
    loader: suspend (String) -> Drawable?,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp
) {
    var bitmap by remember(packageName) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(packageName) {
        val drawable = loader(packageName)
        bitmap = drawable?.let {
            withContext(Dispatchers.Default) {
                runCatching { it.toBitmap(72, 72).asImageBitmap() }.getOrNull()
            }
        }
    }

    val bmp = bitmap
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = null,
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(5.dp))
        )
    } else {
        Box(
            modifier = modifier
                .size(size)
                .clip(RoundedCornerShape(5.dp))
                .background(CoreColors.SurfaceElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = null,
                tint = CoreColors.TextMuted,
                modifier = Modifier.size(size * 0.65f)
            )
        }
    }
}

@Composable
fun SheetActionButton(
    text: String,
    icon: ImageVector,
    accentColor: Color,
    filled: Boolean = false,
    onClick: () -> Unit
) {
    if (filled) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(7.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accentColor.copy(alpha = 0.2f),
                contentColor = accentColor
            ),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.85f)),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(7.dp),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = CoreColors.SurfaceElevated,
                contentColor = accentColor
            ),
            border = BorderStroke(1.dp, CoreColors.Border),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp)
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
    }
}

/**
 * Windows-11-Dialog „Neuen Task ausführen“: Startet eine App per Paketname oder führt einen ADB-Shell-Befehl aus.
 */
@Composable
fun RunNewTaskDialog(
    adbConnected: Boolean,
    onRunShell: (String) -> Unit,
    onLaunchPackage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var input by remember { mutableStateOf("") }
    var isShellMode by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CoreColors.Surface,
        titleContentColor = CoreColors.TextPrimary,
        icon = {
            Icon(
                imageVector = if (isShellMode) Icons.Rounded.Terminal else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = CoreColors.Accent
            )
        },
        title = {
            Text("Neuen Task ausführen", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Gib den Namen eines ADB-Shell-Befehls oder ein Android-Paket ein, das CoreTask starten soll.",
                    color = CoreColors.TextSecondary,
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        text = "Shell-Befehl",
                        accentColor = if (isShellMode) CoreColors.Accent else CoreColors.TextMuted,
                        onClick = { isShellMode = true }
                    )
                    StatusPill(
                        text = "App starten",
                        accentColor = if (!isShellMode) CoreColors.Accent else CoreColors.TextMuted,
                        onClick = { isShellMode = false }
                    )
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            if (isShellMode) "z. B. am force-stop com.example.app" else "z. B. com.android.settings",
                            color = CoreColors.TextMuted,
                            fontSize = 12.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = CoreColors.Bg,
                        unfocusedContainerColor = CoreColors.Bg,
                        focusedBorderColor = CoreColors.Accent,
                        unfocusedBorderColor = CoreColors.Border,
                        focusedTextColor = CoreColors.TextPrimary,
                        unfocusedTextColor = CoreColors.TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!adbConnected && isShellMode) {
                    Text(
                        text = "Hinweis: Für Shell-Befehle zuerst im Bereich „ADB & Einstellungen“ verbinden.",
                        color = CoreColors.Warn,
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = input.trim()
                    if (trimmed.isNotEmpty()) {
                        if (isShellMode) onRunShell(trimmed) else onLaunchPackage(trimmed)
                        onDismiss()
                    }
                },
                enabled = input.isNotBlank(),
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CoreColors.Accent,
                    contentColor = CoreColors.OnAccent
                )
            ) {
                Text("Ausführen", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen", color = CoreColors.TextSecondary)
            }
        }
    )
}

/**
 * Roter Sicherheits-Bestätigungsdialog für Stufe-2-System-Apps & -Services (SYSTEM_WARN).
 */
@Composable
fun SystemWarnConfirmDialog(
    title: String,
    targetName: String,
    actionDescription: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CoreColors.Surface,
        titleContentColor = CoreColors.Danger,
        textContentColor = CoreColors.TextPrimary,
        icon = {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(CoreColors.Danger.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = CoreColors.Danger,
                    modifier = Modifier.size(22.dp)
                )
            }
        },
        title = {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = targetName,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = CoreColors.Warn,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$actionDescription\n\nDies ist eine System-Komponente. Das Stoppen oder Deaktivieren kann einzelne Gerätefunktionen beeinträchtigen. Du kannst sie jederzeit in CoreTask wieder aktivieren.",
                    fontSize = 12.5.sp,
                    color = CoreColors.TextSecondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CoreColors.Danger,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text("Trotzdem ausführen", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Abbrechen", color = CoreColors.TextSecondary)
            }
        }
    )
}
