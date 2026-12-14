package com.dhaamsolutions.buniyaad

import android.content.Context
import com.google.android.gms.location.Priority
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Phone notifications for the app. The server sends app phones a data message (title, body, rule, id),
 * and this shows it. "rule = where" is "Where is he now?": a rep's phone answers it by itself.
 */
class Push : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Store.setToken(this, token)
        runBlocking { withTimeoutOrNull(10_000) { sendToken(this@Push, token) } }
    }

    override fun onMessageReceived(m: RemoteMessage) {
        val d = m.data
        val rule = d["rule"] ?: ""
        val title = d["title"] ?: m.notification?.title ?: ""
        val body = d["body"] ?: m.notification?.body ?: ""
        if (rule == "where" && Quiet.consented(this) && Perm.always(this) && Perm.gpsOn(this)) {
            val ok = runBlocking { withTimeoutOrNull(18_000) { runCatching { Where.answer(this@Push) }.getOrDefault(false) } }
            if (ok == true) return
        }
        Notes.alert(this, title, body, rule, d["id"] ?: "", d["urgent"] == "1")
    }

    companion object {
        /** Keeps this phone's notification address in tokens/<person>.android */
        suspend fun sendToken(c: Context, token: String) {
            val uid = Store.uid(c) ?: return
            if (FirebaseAuth.getInstance().currentUser == null || token.isEmpty()) return
            val key = "$uid|$token"
            if (Store.tokenSentFor(c) == key) return
            runCatching {
                FirebaseFirestore.getInstance().document("tokens/$uid")
                    .set(hashMapOf("android" to FieldValue.arrayUnion(token), "at" to System.currentTimeMillis()), SetOptions.merge()).await()
                Store.setTokenSentFor(c, key)
            }
        }

        suspend fun ensureToken(c: Context) {
            val t = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull() ?: return
            Store.setToken(c, t)
            sendToken(c, t)
        }

        /** Before someone signs out: this phone stops getting their notifications */
        suspend fun dropToken(c: Context) {
            val uid = Store.uid(c) ?: return
            val t = Store.token(c).ifEmpty { return }
            runCatching {
                FirebaseFirestore.getInstance().document("tokens/$uid")
                    .set(hashMapOf("android" to FieldValue.arrayRemove(t)), SetOptions.merge()).await()
            }
            Store.setTokenSentFor(c, "")
        }
    }
}

/** "Where is he now?": find today's open question, read GPS once, answer it and tell the person who asked */
object Where {
    suspend fun answer(c: Context): Boolean {
        val uid = Store.uid(c) ?: return false
        if (FirebaseAuth.getInstance().currentUser == null) return false
        val db = FirebaseFirestore.getInstance()
        val today = Ist.date()
        val open = db.collection("lq/$uid/r").whereEqualTo("d", today).whereEqualTo("state", "asked").get().await()
            .documents.maxByOrNull { it.getLong("m") ?: 0L } ?: return false
        val loc = Quiet.where(c, Priority.PRIORITY_HIGH_ACCURACY, 14_000) ?: return false
        val near = Store.dealers(c).minByOrNull { Track.dist(loc.latitude, loc.longitude, it.lat, it.lng) }
        val nearM = near?.let { Track.dist(loc.latitude, loc.longitude, it.lat, it.lng).roundToInt() }
        val upd = hashMapOf<String, Any>(
            "state" to "sent", "am" to Ist.min(), "via" to "app",
            "g" to hashMapOf("lat" to loc.latitude, "lng" to loc.longitude, "acc" to (if (loc.hasAccuracy()) loc.accuracy.roundToInt() else 0)),
            "_at" to FieldValue.serverTimestamp()
        )
        if (near != null && nearM != null) upd["near"] = hashMapOf("id" to near.id, "name" to near.name, "m" to nearM)
        open.reference.set(upd, SetOptions.merge()).await()
        Track.add(c, loc, "w", force = true)

        // The person who asked gets the usual "location came in" notification
        val by = open.getString("by")
        if (!by.isNullOrEmpty()) runCatching {
            val name = Store.user(c)?.optString("name")?.substringBefore(" ")?.ifEmpty { null } ?: "The rep"
            val radius = Store.user(c)?.optInt("radius", 100) ?: 100
            val place = when {
                near == null || nearM == null -> "Location received"
                nearM <= radius -> "At ${near.name}"
                nearM < 1000 -> "$nearM m from ${near.name}"
                else -> String.format("%.1f km from %s", nearM / 1000.0, near.name)
            }
            val id = "lqa" + System.currentTimeMillis()
            db.document("inbox/${Store.safe(by)}/r/$id").set(hashMapOf(
                "rule" to "where", "title" to "$name's location came in", "body" to place,
                "by" to (Store.user(c)?.optString("id")?.ifEmpty { null } ?: uid), "at" to System.currentTimeMillis(), "d" to today, "urgent" to false
            )).await()
        }
        return true
    }
}
