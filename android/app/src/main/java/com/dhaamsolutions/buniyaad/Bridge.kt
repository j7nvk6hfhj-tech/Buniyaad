package com.dhaamsolutions.buniyaad

import android.os.Build
import android.webkit.JavascriptInterface
import androidx.lifecycle.lifecycleScope
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * window.BNYApp in the page. Answers that take time come back through window.__bnyAppCb(id, data).
 * The page tells the app who is signed in (setUser) and about check-ins and "Reached home" (event).
 */
class Bridge(private val a: MainActivity) {
    @JavascriptInterface
    fun info(): String = JSONObject().put("app", true).put("ver", BuildConfig.VERSION_CODE).put("name", BuildConfig.VERSION_NAME)
        .put("sdk", Build.VERSION.SDK_INT).put("brand", Build.MANUFACTURER ?: "").put("model", Build.MODEL ?: "").toString()

    @JavascriptInterface fun signIn(cb: String) { a.signIn(cb) }
    @JavascriptInterface fun signOut() { a.signOut() }

    /** Who is signed in, the work-hour rules, holidays, leave and the dealers with a pin */
    @JavascriptInterface
    fun setUser(json: String) {
        val c = a.applicationContext
        val next = runCatching { JSONObject(json) }.getOrNull() ?: return
        val prev = Store.user(c)
        if (prev != null && prev.optString("uid") != next.optString("uid")) {
            // A different person on this phone: forget the last person's day
            a.lifecycleScope.launch(Dispatchers.IO) { runCatching { Quiet.stop(c) } }
            Store.clearFences(c)
        }
        Store.setUser(c, json)
        a.lifecycleScope.launch(Dispatchers.IO) { runCatching { Quiet.sync(c); Push.ensureToken(c) } }
    }

    /** {k:"visit"|"in"|"once"|"home", dealer, t} */
    @JavascriptInterface
    fun event(json: String) {
        val c = a.applicationContext
        val j = runCatching { JSONObject(json) }.getOrNull() ?: return
        val t = j.optLong("t", System.currentTimeMillis())
        when (j.optString("k")) {
            "visit" -> { val d = j.optString("dealer"); if (d.isNotEmpty()) { Store.setChecked(c, d, t); Notes.clearNudge(c, d) }; Store.setDayFlag(c, "started") }
            "in", "once" -> Store.setDayFlag(c, "started")
            "home" -> Store.setDayFlag(c, "home")
            "unhome" -> Store.setDayFlag(c, "home", false)
        }
        a.lifecycleScope.launch(Dispatchers.IO) { runCatching { Quiet.sync(c) } }
    }

    /** Everything the setup screen needs to show what is still missing */
    @JavascriptInterface
    fun status(): String {
        val c = a.applicationContext
        return Perm.summary(c).put("active", Store.active(c)).put("consent", Quiet.consented(c)).put("inHours", Quiet.inHours(c))
            .put("fenceErr", Store.fenceErr(c)).put("mockAt", Store.lastMock(c)).put("lastT", Store.lastT(c))
            .put("native", FirebaseAuth.getInstance().currentUser?.email ?: "").put("ver", BuildConfig.VERSION_CODE).toString()
    }

    /** loc, always, activity, notif, battery, oem, gps, camera, app */
    @JavascriptInterface fun ask(what: String) { a.ask(what) }
    @JavascriptInterface fun fix(cb: String) { a.fix(cb) }
    @JavascriptInterface fun save(name: String, mime: String, b64: String) { a.saveFile(name, mime, b64) }
    @JavascriptInterface fun open(url: String) { a.openExternal(url) }

    /** {ver, latest, installs}: the website shows "Update" when the phone is behind */
    @JavascriptInterface
    fun updateInfo(): String = JSONObject().put("ver", BuildConfig.VERSION_CODE).put("latest", Updater.latestKnown(a.applicationContext))
        .put("installs", Updater.canInstall(a.applicationContext)).toString()
    /** The rep pressed Update */
    @JavascriptInterface
    fun update() {
        val c = a.applicationContext
        if (!Updater.canInstall(c)) { a.ask("installs"); return }
        a.toast(if (Store.user(c)?.optString("lang") == "hi") "नया वर्शन डाउनलोड हो रहा है…" else "Downloading the new version…")
        a.lifecycleScope.launch(Dispatchers.IO) { val r = runCatching { Updater.check(c, now = true) }.getOrDefault("error")
            if (r != "installing" && r != "current") a.toast(if (r == "offline") "No internet. Try again later." else "Update didn't work ($r). Try again later.") }
    }
}
