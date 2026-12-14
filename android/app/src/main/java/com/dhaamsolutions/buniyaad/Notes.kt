package com.dhaamsolutions.buniyaad

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Phone notifications: the app's usual ones, and the one "don't forget to check in" reminder. */
object Notes {
    const val CH_ALERTS = "alerts"
    const val CH_NUDGE = "checkin"

    fun channels(c: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Buniyaad", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "Tasks, orders, approvals and messages" })
        nm.createNotificationChannel(NotificationChannel(CH_NUDGE, "Check-in reminder", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "When you are at a dealer and haven't checked in" })
    }

    private fun hi(c: Context) = Store.user(c)?.optString("lang") == "hi"

    private fun openIntent(c: Context, extras: Map<String, String>, req: Int): PendingIntent {
        val i = Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        extras.forEach { (k, v) -> i.putExtra(k, v) }
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    @SuppressLint("MissingPermission")
    fun alert(c: Context, title: String, body: String, rule: String, id: String, urgent: Boolean) {
        if (!Perm.notif(c)) return
        val n = NotificationCompat.Builder(c, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title.ifEmpty { "Dhaam Buniyaad" })
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openIntent(c, mapOf("rule" to rule, "nid" to id), (rule + id).hashCode()))
            .build()
        NotificationManagerCompat.from(c).notify((rule + "-" + id).hashCode(), n)
    }

    @SuppressLint("MissingPermission")
    fun nudge(c: Context, dealer: Dealer) {
        if (!Perm.notif(c)) return
        val h = hi(c)
        val title = if (h) "आप ${dealer.name} पर हैं" else "You're at ${dealer.name}"
        val body = if (h) "चेक-इन करना न भूलें। यहाँ दबाकर चेक-इन करें।" else "Don't forget to check in. Tap here to check in."
        val n = NotificationCompat.Builder(c, CH_NUDGE)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setTimeoutAfter(60 * 60 * 1000L)
            .setContentIntent(openIntent(c, mapOf("checkin" to dealer.id), ("ci" + dealer.id).hashCode()))
            .build()
        NotificationManagerCompat.from(c).notify(("ci-" + dealer.id).hashCode(), n)
    }

    fun clearNudge(c: Context, dealer: String) {
        NotificationManagerCompat.from(c).cancel(("ci-$dealer").hashCode())
    }
}
