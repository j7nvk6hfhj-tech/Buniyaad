package com.dhaamsolutions.buniyaad

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the phone remembers between wake-ups. The website sends the person and the rules (setUser);
 * Quiet mode keeps its own small notes for today here.
 */
object Store {
    private fun p(c: Context): SharedPreferences = c.getSharedPreferences("bny", Context.MODE_PRIVATE)

    // ---- the person signed in, as the website describes them ----
    fun user(c: Context): JSONObject? = p(c).getString("user", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun setUser(c: Context, json: String?) { p(c).edit().apply { if (json == null) remove("user") else putString("user", json) }.apply() }
    /** The person's id as used in database paths (the website's safeId) */
    fun uid(c: Context): String? = user(c)?.optString("uid")?.takeIf { it.isNotEmpty() }
    fun safe(s: String): String { val x = s.replace("/", "∕"); return if (x == "." || x == ".." || x.isEmpty() || Regex("^__.*__$").matches(x)) "k_$x" else x }

    // ---- today's notes (cleared automatically when the date changes) ----
    private fun day(c: Context): JSONObject {
        val today = Ist.date()
        val j = p(c).getString("day", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        return if (j != null && j.optString("d") == today) j else JSONObject().put("d", today)
    }
    private fun saveDay(c: Context, j: JSONObject) { p(c).edit().putString("day", j.toString()).apply() }
    @Synchronized fun dayFlag(c: Context, k: String): Boolean = day(c).optBoolean(k)
    @Synchronized fun setDayFlag(c: Context, k: String, v: Boolean = true) { val j = day(c); j.put(k, v); saveDay(c, j) }
    private fun dayMap(c: Context, k: String): JSONObject = day(c).optJSONObject(k) ?: JSONObject()
    @Synchronized fun dayMapGet(c: Context, k: String, key: String): Long = dayMap(c, k).optLong(key, 0L)
    @Synchronized fun dayMapPut(c: Context, k: String, key: String, v: Long) {
        val j = day(c); val m = j.optJSONObject(k) ?: JSONObject(); if (v == 0L) m.remove(key) else m.put(key, v); j.put(k, m); saveDay(c, j)
    }
    /** Dealer check-ins today: dealer id → time */
    fun checkedAt(c: Context, dealer: String) = dayMapGet(c, "chk", dealer)
    fun setChecked(c: Context, dealer: String, t: Long) = dayMapPut(c, "chk", dealer, t)
    /** Inside a dealer's circle now: dealer id → arrival time */
    fun insideSince(c: Context, dealer: String) = dayMapGet(c, "in", dealer)
    fun setInside(c: Context, dealer: String, t: Long) = dayMapPut(c, "in", dealer, t)
    /** Reminder already shown for the visit that began at this arrival time */
    fun nudgedFor(c: Context, dealer: String) = dayMapGet(c, "nud", dealer)
    fun setNudged(c: Context, dealer: String, arrival: Long) = dayMapPut(c, "nud", dealer, arrival)

    // ---- the last point sent ----
    fun lastT(c: Context) = p(c).getLong("lastT", 0L)
    fun lastLat(c: Context) = p(c).getFloat("lastLa", 0f).toDouble()
    fun lastLng(c: Context) = p(c).getFloat("lastLn", 0f).toDouble()
    fun setLast(c: Context, lat: Double, lng: Double, t: Long) {
        p(c).edit().putFloat("lastLa", lat.toFloat()).putFloat("lastLn", lng.toFloat()).putLong("lastT", t).apply()
    }
    fun lastStatusT(c: Context) = p(c).getLong("stT", 0L)
    fun setLastStatusT(c: Context, t: Long) { p(c).edit().putLong("stT", t).apply() }
    fun lastMock(c: Context) = p(c).getLong("mockT", 0L)
    fun setLastMock(c: Context, t: Long) { p(c).edit().putLong("mockT", t).apply() }

    // ---- circles registered with Android ----
    fun fenceDate(c: Context) = p(c).getString("fDate", "") ?: ""
    fun fenceLat(c: Context) = p(c).getFloat("fLa", 0f).toDouble()
    fun fenceLng(c: Context) = p(c).getFloat("fLn", 0f).toDouble()
    fun setFences(c: Context, date: String, lat: Double, lng: Double) {
        p(c).edit().putString("fDate", date).putFloat("fLa", lat.toFloat()).putFloat("fLn", lng.toFloat()).apply()
    }
    fun clearFences(c: Context) { p(c).edit().remove("fDate").apply() }
    fun fenceErr(c: Context) = p(c).getString("fErr", "") ?: ""
    fun setFenceErr(c: Context, e: String) { p(c).edit().putString("fErr", e).apply() }
    fun active(c: Context) = p(c).getBoolean("active", false)
    fun setActive(c: Context, v: Boolean) { p(c).edit().putBoolean("active", v).apply() }

    // ---- notifications ----
    fun token(c: Context) = p(c).getString("fcm", "") ?: ""
    fun setToken(c: Context, t: String) { p(c).edit().putString("fcm", t).apply() }
    fun tokenSentFor(c: Context) = p(c).getString("fcmFor", "") ?: ""
    fun setTokenSentFor(c: Context, v: String) { p(c).edit().putString("fcmFor", v).apply() }

    // ---- helpers for the website's lists ----
    fun dealers(c: Context): List<Dealer> {
        val a = user(c)?.optJSONArray("dealers") ?: return emptyList()
        val out = ArrayList<Dealer>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val la = o.optDouble("la", Double.NaN); val ln = o.optDouble("ln", Double.NaN)
            if (la.isNaN() || ln.isNaN()) continue
            out.add(Dealer(o.optString("id"), o.optString("n"), la, ln))
        }
        return out
    }
    fun strList(a: JSONArray?): Set<String> { val s = HashSet<String>(); if (a != null) for (i in 0 until a.length()) s.add(a.optString(i)); return s }
}

data class Dealer(val id: String, val name: String, val lat: Double, val lng: Double)
