package com.dhaamsolutions.buniyaad

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Runs a short job after Android wakes the app (it allows about ten seconds) */
private fun BroadcastReceiver.work(block: suspend () -> Unit) {
    val pr = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        try { withTimeoutOrNull(9_000) { block() } } catch (_: Throwable) { } finally { pr.finish() }
    }
}

/** Dealer circles and the moving circle */
class FenceReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val ev = GeofencingEvent.fromIntent(i) ?: return
        if (ev.hasError()) {
            Store.setFenceErr(c, GeofenceStatusCodes.getStatusCodeString(ev.errorCode))
            if (ev.errorCode == GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE) Store.clearFences(c)   // drawn again when Location is back on
            return
        }
        if (!Store.active(c)) return
        val loc = ev.triggeringLocation
        val tr = ev.geofenceTransition
        val ids = ev.triggeringGeofences?.map { it.requestId } ?: return
        work {
            val now = System.currentTimeMillis()
            var moved = false
            for (id in ids) {
                if (id == "mv") {
                    if (tr == Geofence.GEOFENCE_TRANSITION_EXIT && loc != null) { Track.add(c, loc, "c", force = true); moved = true }
                    continue
                }
                if (!id.startsWith("d:")) continue
                val d = id.substring(2)
                when (tr) {
                    Geofence.GEOFENCE_TRANSITION_ENTER -> if (Store.insideSince(c, d) == 0L) {
                        Store.setInside(c, d, now)
                        if (loc != null) Track.add(c, loc, "in", dealer = d)
                    }
                    Geofence.GEOFENCE_TRANSITION_EXIT -> {
                        // only a dealer he was noted arriving at (Android can report "left" for circles just drawn)
                        if (Store.insideSince(c, d) != 0L) {
                            Store.setInside(c, d, 0L)
                            if (loc != null) { Track.add(c, loc, "out", dealer = d); moved = true }
                        }
                        Notes.clearNudge(c, d)
                    }
                    Geofence.GEOFENCE_TRANSITION_DWELL -> {
                        if (Store.insideSince(c, d) == 0L) {
                            Store.setInside(c, d, now - Cfg.DWELL_MS)
                            if (loc != null) Track.add(c, loc, "in", dealer = d)
                        }
                        val arrival = Store.insideSince(c, d)
                        // One reminder per visit, and none if the rep has checked in at this dealer today
                        if (Store.checkedAt(c, d) == 0L && Store.nudgedFor(c, d) != arrival) {
                            Store.dealers(c).firstOrNull { it.id == d }?.let { Notes.nudge(c, it) }
                            Store.setNudged(c, d, arrival)
                        }
                    }
                }
            }
            if (moved && loc != null) Quiet.afterPoint(c, loc)
        }
    }
}

/** Started or stopped moving */
class ActivityReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!ActivityTransitionResult.hasResult(i)) return
        val last = ActivityTransitionResult.extractResult(i)?.transitionEvents?.lastOrNull() ?: return
        if (!Store.active(c)) return
        val stopped = last.activityType == DetectedActivity.STILL && last.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER
        work {
            val loc = Quiet.where(c, Priority.PRIORITY_BALANCED_POWER_ACCURACY, 6_000) ?: return@work
            if (Track.add(c, loc, if (stopped) "s" else "v")) Quiet.afterPoint(c, loc)
        }
    }
}

/** A location another app asked for: free to keep */
class PassiveReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val loc = LocationResult.extractResult(i)?.lastLocation ?: return
        if (!Store.active(c)) return
        work { if (Track.add(c, loc, "o")) Quiet.afterPoint(c, loc) }
    }
}

/** Start and end of work hours, phone restart, app update */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) = SyncWorker.now(c)
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.clearFences(c)        // Android forgets the circles after a restart
        Store.setActive(c, false)
        SyncWorker.now(c)
    }
}

class SyncWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        runCatching { Quiet.sync(applicationContext, force = true) }
        return Result.success()
    }
    companion object {
        fun now(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork("sync", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<SyncWorker>().build())
        }
    }
}

class UpdateWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result { runCatching { Updater.check(applicationContext) }; return Result.success() }
}

/** Every 15 minutes or so (Android decides): the regular check, and "Location off" if it is off */
class QuietWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        val c = applicationContext
        runCatching {
            Quiet.sync(c)
            if (Store.active(c)) {
                if (!Perm.gpsOn(c) || !Perm.always(c)) { Track.state(c); return Result.success() }
                if (Store.fenceErr(c).isNotEmpty() || Store.fenceDate(c).isEmpty()) Quiet.sync(c, force = true)
                val loc = Quiet.where(c, Priority.PRIORITY_BALANCED_POWER_ACCURACY, 25_000)
                if (loc != null) { if (Track.add(c, loc, "p")) Quiet.afterPoint(c, loc) } else Track.state(c)
            }
            Push.ensureToken(c)
        }
        return Result.success()
    }
}
