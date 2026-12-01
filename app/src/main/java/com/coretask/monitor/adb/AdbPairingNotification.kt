package com.coretask.monitor.adb

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.coretask.monitor.MainActivity
import com.coretask.monitor.R

/**
 * Verwaltet die Direct-Reply-Benachrichtigung für Wireless-ADB-Pairing ohne Split-Screen.
 */
object AdbPairingNotification {

    const val CHANNEL_ID = "coretask_pairing"
    const val NOTIFICATION_ID = 4021
    const val KEY_PAIRING_CODE = "key_pairing_code"
    const val ACTION_PAIR_REPLY = "com.coretask.monitor.ACTION_PAIR_REPLY"
    const val ACTION_PAIR_DISMISSED = "com.coretask.monitor.ACTION_PAIR_DISMISSED"

    @Volatile
    var isPairingActive: Boolean = false

    fun canPostNotifications(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun notifySafely(context: Context, notif: Notification) {
        if (!canPostNotifications(context)) return
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notif) }
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Wireless-ADB-Kopplung",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Ermöglicht die Eingabe des 6-stelligen Kopplungscodes direkt aus der Benachrichtigungsleiste."
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    fun showPairingPrompt(context: Context, pairingPort: Int?, errorNote: String? = null) {
        ensureChannel(context)
        isPairingActive = true

        val replyIntent = Intent(context, AdbPairingReceiver::class.java).apply {
            action = ACTION_PAIR_REPLY
        }
        val replyPendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val replyPending = PendingIntent.getBroadcast(context, 1001, replyIntent, replyPendingFlags)

        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("6-stelliger Kopplungscode")
            .build()

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Code eingeben",
            replyPending
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        val openAppIntent = PendingIntent.getActivity(
            context,
            1002,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (pairingPort != null) {
            "Pairing-Port $pairingPort erkannt!"
        } else {
            "Warte auf Wireless-Pairing-Dialog…"
        }
        val body = buildString {
            if (!errorNote.isNullOrBlank()) {
                append("$errorNote\n")
            }
            if (pairingPort != null) {
                append("Tippe auf „Code eingeben“ und sende die 6 Ziffern aus den Entwickleroptionen.")
            } else {
                append("Öffne „Kabelloses Debugging“ → „Gerät mit Kopplungscode koppeln“. Der Port wird automatisch erkannt.")
            }
        }

        val dismissPending = PendingIntent.getBroadcast(
            context,
            1004,
            Intent(context, AdbPairingReceiver::class.java).apply {
                action = ACTION_PAIR_DISMISSED
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppIntent)
            .setDeleteIntent(dismissPending)
            .setOngoing(false)
            .addAction(replyAction)
            .build()

        notifySafely(context, notif)
    }

    fun showPairingProgress(context: Context, text: String) {
        ensureChannel(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("CoreTask koppelt…")
            .setContentText(text)
            .setProgress(0, 0, true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        notifySafely(context, notif)
    }

    fun showPairingSuccess(context: Context, detail: String) {
        ensureChannel(context)
        isPairingActive = false
        val openAppIntent = PendingIntent.getActivity(
            context,
            1003,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("CoreTask gekoppelt & bereit!")
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent)
            .build()
        notifySafely(context, notif)
    }

    fun cancel(context: Context) {
        isPairingActive = false
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}
