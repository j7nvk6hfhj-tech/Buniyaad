package com.dhaamsolutions.buniyaad

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps the app up to date by itself. Every GitHub release carries version.txt (the version number) and buniyaad.apk.
 * When a newer one is out, the app downloads it and installs it over itself:
 *   - Android 12 and newer: without anyone tapping anything (allowed for an app updating itself),
 *     done only while the app isn't on screen, so nobody is interrupted;
 *   - older phones, or if the phone insists: a notification "Buniyaad update ready – tap to install".
 * The update keeps everything: sign-in, settings and Quiet mode.
 */
object Updater {
    private const val BASE = "https://github.com/j7nvk6hfhj-tech/Buniyaad/releases/latest/download/"
    @Volatile var foreground = false

    private fun get(url: String, timeout: Int = 20_000): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = timeout; readTimeout = timeout; instanceFollowRedirects = true }

    /** The newest version number on GitHub, or null without internet */
    suspend fun latest(): Int? = withContext(Dispatchers.IO) {
        runCatching { get(BASE + "version.txt").inputStream.bufferedReader().readText().trim().toInt() }.getOrNull()
    }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    /**
     * Checks GitHub (at most every 3 hours unless asked by the rep) and updates when there is something newer.
     * now = true: the rep pressed Update, so it goes ahead even while the app is open.
     */
    suspend fun check(c: Context, now: Boolean = false): String {
        val p = c.getSharedPreferences("bny", Context.MODE_PRIVATE)
        val last = p.getLong("updT", 0L)
        if (!now && System.currentTimeMillis() - last < 3 * 3600_000L) return "later"
        p.edit().putLong("updT", System.currentTimeMillis()).apply()
        val v = latest() ?: return "offline"
        p.edit().putInt("updLatest", v).apply()
        if (v <= BuildConfig.VERSION_CODE) return "current"
        if (!now && foreground) return "waiting"
        if (!canInstall(c)) { if (!now) readyNote(c, null); return "permission" }
        val f = withContext(Dispatchers.IO) { download(c) } ?: return "download failed"
        withContext(Dispatchers.IO) { install(c, f) }
        return "installing"
    }

    fun latestKnown(c: Context) = c.getSharedPreferences("bny", Context.MODE_PRIVATE).getInt("updLatest", 0)

    private fun download(c: Context): File? = runCatching {
        val f = File(c.cacheDir, "update.apk")
        get(BASE + "buniyaad.apk", 60_000).inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        if (f.length() < 1_000_000) null else f
    }.getOrNull()

    @SuppressLint("WrongConstant")
    private fun install(c: Context, f: File) {
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("base.apk", 0, f.length()).use { out -> f.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val done = PendingIntent.getBroadcast(c, 31, Intent(c, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            s.commit(done.intentSender)
        }
    }

    /** "Update ready – tap to install": opens Android's install screen, or the setting that allows it */
    @SuppressLint("MissingPermission")
    fun readyNote(c: Context, confirm: Intent?) {
        if (!Perm.notif(c)) return
        val hi = Store.user(c)?.optString("lang") == "hi"
        val open = confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: Intent(c, MainActivity::class.java).putExtra("rule", "appupdate")
        val pi = PendingIntent.getActivity(c, 32, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, Notes.CH_ALERTS).setSmallIcon(R.drawable.ic_note)
            .setContentTitle(if (hi) "बुनियाद का नया वर्शन तैयार है" else "Buniyaad update ready")
            .setContentText(if (hi) "इंस्टॉल करने के लिए यहाँ दबाएँ" else "Tap to install")
            .setAutoCancel(true).setContentIntent(pi).build()
        NotificationManagerCompat.from(c).notify(7001, n)
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val confirm = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null && Updater.foreground) runCatching { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                else Updater.readyNote(c, confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> { }
            else -> c.getSharedPreferences("bny", Context.MODE_PRIVATE).edit().putLong("updT", 0L).apply()   // try again at the next check
        }
    }
}
