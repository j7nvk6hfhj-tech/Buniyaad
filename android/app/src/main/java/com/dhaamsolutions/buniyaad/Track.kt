package com.dhaamsolutions.buniyaad

import android.content.Context
import android.location.Location
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.round

/**
 * Writes Quiet mode's notes to the database, one record per rep per day: trk/<date>/r/<person id>
 *   pts: the points (t time, la/ln place, a accuracy in metres, k what happened, dl dealer, mk fake GPS, b battery)
 *   st:  the phone's state at the last write (GPS on, permissions, battery), so the office sees "Location off" and the like
 * Kinds: in/out = reached/left a dealer, c = moved out of the circle, s = stopped, v = started moving,
 *        p = regular check, o = from another app, w = "Where is he now?", st = state only
 */
object Track {
    private fun isMock(l: Location): Boolean =
        if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider

    fun dist(la1: Double, ln1: Double, la2: Double, ln2: Double): Float {
        val r = FloatArray(1); Location.distanceBetween(la1, ln1, la2, ln2, r); return r[0]
    }

    fun status(c: Context, t: Long): HashMap<String, Any> = hashMapOf(
        "at" to t, "gps" to Perm.gpsOn(c), "always" to Perm.always(c), "act" to Perm.activity(c),
        "notif" to Perm.notif(c), "bat" to Perm.battery(c), "batFree" to Perm.batteryFree(c),
        "on" to Store.active(c), "fenceErr" to Store.fenceErr(c), "ver" to BuildConfig.VERSION_CODE,
        "mockAt" to Store.lastMock(c), "model" to (Build.MANUFACTURER + " " + Build.MODEL)
    )

    private fun ref(c: Context, date: String) = Store.uid(c)?.let { FirebaseFirestore.getInstance().document("trk/$date/r/$it") }

    /**
     * Saves one point. Small repeats are skipped: a point closer than 40 m to the last one, within 10 minutes,
     * unless it is a dealer arrival/departure or an answer to "Where is he now?".
     * Returns true when a point was written.
     */
    fun add(c: Context, loc: Location, kind: String, dealer: String? = null, force: Boolean = false): Boolean {
        if (FirebaseAuth.getInstance().currentUser == null) return false
        val t = System.currentTimeMillis()
        val mock = isMock(loc)
        if (mock) Store.setLastMock(c, t)
        if (!force && dealer == null && !mock) {
            if (loc.hasAccuracy() && loc.accuracy > 500f) return false
            val lt = Store.lastT(c)
            if (lt > 0 && t - lt < 10 * 60_000L && dist(loc.latitude, loc.longitude, Store.lastLat(c), Store.lastLng(c)) < 40f) {
                if (t - Store.lastStatusT(c) > 15 * 60_000L) state(c)
                return false
            }
        }
        val date = Ist.date(t)
        val doc = ref(c, date) ?: return false
        val pt = hashMapOf<String, Any>(
            "t" to t, "la" to r6(loc.latitude), "ln" to r6(loc.longitude),
            "a" to (if (loc.hasAccuracy()) loc.accuracy.toInt() else 0), "k" to kind, "b" to Perm.battery(c)
        )
        if (dealer != null) pt["dl"] = dealer
        if (mock) pt["mk"] = 1
        if (loc.time > 0 && t - loc.time > 2 * 60_000L) pt["age"] = ((t - loc.time) / 1000).toInt()
        doc.set(hashMapOf("uid" to Store.uid(c)!!, "d" to date, "pts" to FieldValue.arrayUnion(pt),
            "st" to status(c, t), "_at" to FieldValue.serverTimestamp()), SetOptions.merge())
        Store.setLast(c, loc.latitude, loc.longitude, t)
        Store.setLastStatusT(c, t)
        flushSoon(c)
        return true
    }

    /** Only the phone's state (for example "Location is off") */
    fun state(c: Context) {
        if (FirebaseAuth.getInstance().currentUser == null) return
        val t = System.currentTimeMillis(); val date = Ist.date(t)
        val doc = ref(c, date) ?: return
        doc.set(hashMapOf("uid" to Store.uid(c)!!, "d" to date, "st" to status(c, t), "_at" to FieldValue.serverTimestamp()), SetOptions.merge())
        Store.setLastStatusT(c, t)
        flushSoon(c)
    }

    private fun r6(x: Double) = round(x * 1e6) / 1e6

    /** Makes sure the saved notes reach the database even if the phone goes back to sleep straight away */
    fun flushSoon(c: Context) {
        WorkManager.getInstance(c).enqueueUniqueWork("flush", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<FlushWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build())
    }
}

class FlushWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        if (FirebaseAuth.getInstance().currentUser == null) return Result.success()
        val ok = withTimeoutOrNull(60_000) { runCatching { FirebaseFirestore.getInstance().waitForPendingWrites().await() }.isSuccess }
        return if (ok == true) Result.success() else Result.retry()
    }
}
