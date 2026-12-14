package com.dhaamsolutions.buniyaad

import java.time.Instant
import java.time.ZoneId

/** India time: today's date as yyyy-mm-dd and minutes since midnight, like the website uses. */
object Ist {
    private val Z: ZoneId = ZoneId.of("Asia/Kolkata")
    fun date(t: Long = System.currentTimeMillis()): String = Instant.ofEpochMilli(t).atZone(Z).toLocalDate().toString()
    fun min(t: Long = System.currentTimeMillis()): Int { val z = Instant.ofEpochMilli(t).atZone(Z); return z.hour * 60 + z.minute }
    /** 0 = Sunday … 6 = Saturday */
    fun weekday(t: Long = System.currentTimeMillis()): Int = Instant.ofEpochMilli(t).atZone(Z).dayOfWeek.value % 7
    /** The moment today (or tomorrow, if already past) reaches the given minute of the day */
    fun next(minute: Int, now: Long = System.currentTimeMillis()): Long {
        val z = Instant.ofEpochMilli(now).atZone(Z)
        var at = z.toLocalDate().atStartOfDay(Z).plusMinutes(minute.toLong())
        if (!at.toInstant().isAfter(Instant.ofEpochMilli(now))) at = at.plusDays(1)
        return at.toInstant().toEpochMilli()
    }
}
