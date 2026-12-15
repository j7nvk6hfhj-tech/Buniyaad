package com.dhaamsolutions.buniyaad

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Quiet mode: no permanent notification. Android wakes the app only when something happens:
 *   - the rep reaches or leaves a dealer (a circle around each nearby dealer),
 *   - the rep moves out of a 300 m circle around the last point (then a new circle is drawn there),
 *   - the rep starts or stops moving,
 *   - another app on the phone gets a location,
 *   - every 15-30 minutes, a regular check (Android decides the exact time).
 * Only on working days, from half an hour before the start time (or the first check-in) until
 * "Reached home" or the "home by" time.
 */
object Quiet {
    private const val MV = "mv"
    /** One change at a time: the app, the alarms and the workers can all ask at once */
    private val lock = Mutex()

    // ---------- is it on now? ----------
    fun consented(c: Context): Boolean {
        val u = Store.user(c) ?: return false
        return u.optString("role") == "rep" && u.optBoolean("qm")
    }

    /** Working day and working hours for this rep, right now */
    fun inHours(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val u = Store.user(c) ?: return false
        val d = Ist.date(now); val m = Ist.min(now)
        if (u.has("off") && u.optInt("off", -1) == Ist.weekday(now)) return false
        if (Store.strList(u.optJSONArray("hol")).contains(d)) return false
        if (Store.strList(u.optJSONArray("leave")).contains(d)) return false
        if (Store.dayFlag(c, "home")) return false
        val start = u.optInt("start", 600); val end = u.optInt("homeBy", 1200)
        if (m >= end) return false
        return m >= start - 30 || Store.dayFlag(c, "started")
    }

    fun wanted(c: Context) = consented(c) && FirebaseAuth.getInstance().currentUser != null && inHours(c) && Perm.always(c)

    // ---------- turn on / off ----------
    /** Called whenever anything might have changed. Cheap when nothing did. */
    suspend fun sync(c: Context, force: Boolean = false) = lock.withLock { syncNow(c, force) }

    private suspend fun syncNow(c: Context, force: Boolean) {
        scheduleAlarms(c)
        if (consented(c)) ensurePeriodic(c) else WorkManager.getInstance(c).cancelUniqueWork("quiet")
        if (wanted(c)) {
            if (force || !Store.active(c) || Store.fenceDate(c) != Ist.date()) start(c)
        } else if (Store.active(c)) stop(c)
    }

    @SuppressLint("MissingPermission")
    private suspend fun start(c: Context) {
        Store.setActive(c, true)
        val here = where(c, Priority.PRIORITY_BALANCED_POWER_ACCURACY, 20_000)
        registerFences(c, here)
        runCatching {
            val tr = listOf(
                ActivityTransition.Builder().setActivityType(DetectedActivity.STILL).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
                ActivityTransition.Builder().setActivityType(DetectedActivity.STILL).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT).build(),
                ActivityTransition.Builder().setActivityType(DetectedActivity.IN_VEHICLE).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
                ActivityTransition.Builder().setActivityType(DetectedActivity.ON_BICYCLE).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
                ActivityTransition.Builder().setActivityType(DetectedActivity.WALKING).setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build()
            )
            if (Perm.activity(c)) ActivityRecognition.getClient(c).requestActivityTransitionUpdates(ActivityTransitionRequest(tr), Pi.activity(c)).await()
        }
        runCatching {
            val req = LocationRequest.Builder(Priority.PRIORITY_PASSIVE, 5 * 60_000L)
                .setMinUpdateIntervalMillis(2 * 60_000L).setMinUpdateDistanceMeters(150f).build()
            LocationServices.getFusedLocationProviderClient(c).requestLocationUpdates(req, Pi.passive(c)).await()
        }
        // the first point of the day (not again if one was sent a moment ago)
        if (here != null && System.currentTimeMillis() - Store.lastT(c) > 2 * 60_000L) Track.add(c, here, "p", force = true) else Track.state(c)
    }

    suspend fun stop(c: Context) {
        Store.setActive(c, false)
        Store.clearFences(c)
        runCatching { LocationServices.getGeofencingClient(c).removeGeofences(Pi.fence(c)).await() }
        runCatching { ActivityRecognition.getClient(c).removeActivityTransitionUpdates(Pi.activity(c)).await() }
        runCatching { LocationServices.getFusedLocationProviderClient(c).removeLocationUpdates(Pi.passive(c)).await() }
        Track.state(c)
    }

    /** The nearest dealers (Android allows 100 circles) plus the moving circle */
    @SuppressLint("MissingPermission")
    suspend fun registerFences(c: Context, here: Location?) {
        val g = LocationServices.getGeofencingClient(c)
        runCatching { g.removeGeofences(Pi.fence(c)).await() }
        val la = here?.latitude ?: Store.lastLat(c); val ln = here?.longitude ?: Store.lastLng(c)
        val all = Store.dealers(c)
        val near = if (la == 0.0 && ln == 0.0) all.take(Cfg.MAX_DEALER_FENCES)
                   else all.sortedBy { Track.dist(la, ln, it.lat, it.lng) }.take(Cfg.MAX_DEALER_FENCES)
        var err = ""
        if (near.isNotEmpty()) {
            val fences = near.map {
                Geofence.Builder().setRequestId("d:" + it.id).setCircularRegion(it.lat, it.lng, Cfg.DEALER_RADIUS)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT or Geofence.GEOFENCE_TRANSITION_DWELL)
                    .setLoiteringDelay(Cfg.DWELL_MS).setNotificationResponsiveness(60_000)
                    .setExpirationDuration(Geofence.NEVER_EXPIRE).build()
            }
            val req = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER).addGeofences(fences).build()
            runCatching { g.addGeofences(req, Pi.fence(c)).await() }.onFailure { err = it.message ?: "fences" }
        }
        if (here != null) setMoveCircle(c, here.latitude, here.longitude)?.let { err = it }
        Store.setFenceErr(c, err)
        Store.setFences(c, Ist.date(), la, ln)
    }

    /** A 300 m circle around this spot; leaving it wakes the app. Returns an error text, or null. */
    @SuppressLint("MissingPermission")
    suspend fun setMoveCircle(c: Context, la: Double, ln: Double): String? {
        val f = Geofence.Builder().setRequestId(MV).setCircularRegion(la, ln, Cfg.MOVE_RADIUS)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_EXIT).setNotificationResponsiveness(60_000)
            .setExpirationDuration(Geofence.NEVER_EXPIRE).build()
        val req = GeofencingRequest.Builder().setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_EXIT).addGeofence(f).build()
        return runCatching { LocationServices.getGeofencingClient(c).addGeofences(req, Pi.fence(c)).await() }.exceptionOrNull()?.message
    }

    /** After every new point: redraw the moving circle there, and pick new dealers after a long ride */
    suspend fun afterPoint(c: Context, loc: Location) = lock.withLock {
        if (!Store.active(c)) return@withLock
        if (Track.dist(loc.latitude, loc.longitude, Store.fenceLat(c), Store.fenceLng(c)) > Cfg.REFRESH_KM * 1000) registerFences(c, loc)
        else setMoveCircle(c, loc.latitude, loc.longitude)
    }

    // ---------- location ----------
    @SuppressLint("MissingPermission")
    suspend fun where(c: Context, priority: Int, timeoutMs: Long): Location? {
        if (!Perm.anyLoc(c)) return null
        val f = LocationServices.getFusedLocationProviderClient(c)
        val cur = withTimeoutOrNull(timeoutMs) {
            runCatching {
                f.getCurrentLocation(CurrentLocationRequest.Builder().setPriority(priority).setMaxUpdateAgeMillis(60_000)
                    .setDurationMillis(timeoutMs).build(), null).await()
            }.getOrNull()
        }
        return cur ?: runCatching { f.lastLocation.await() }.getOrNull()
    }

    // ---------- timing ----------
    /** Wake up at the start and the end of work hours */
    fun scheduleAlarms(c: Context) {
        val u = Store.user(c) ?: return
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (!consented(c)) { am.cancel(Pi.alarm(c, 1)); am.cancel(Pi.alarm(c, 2)); return }
        val start = u.optInt("start", 600) - 30; val end = u.optInt("homeBy", 1200)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Ist.next(start), Pi.alarm(c, 1))
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Ist.next(end), Pi.alarm(c, 2))
    }

    fun ensurePeriodic(c: Context) {
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("quiet", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<QuietWorker>(15, TimeUnit.MINUTES).build())
    }
}

/** PendingIntents for Android to wake the app with */
object Pi {
    private const val F = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    fun fence(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 11, Intent(c, FenceReceiver::class.java), F)
    fun activity(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 12, Intent(c, ActivityReceiver::class.java), F)
    fun passive(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 13, Intent(c, PassiveReceiver::class.java), F)
    fun alarm(c: Context, n: Int): PendingIntent =
        PendingIntent.getBroadcast(c, 20 + n, Intent(c, AlarmReceiver::class.java).putExtra("n", n),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
