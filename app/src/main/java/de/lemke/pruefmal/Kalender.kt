package de.lemke.pruefmal

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Termine in einen Kalender eintragen: eigener Kalender „PrüfMal“ oder ein vorhandener
 * (z. B. Google- oder Outlook-Kalender). In fremden Kalendern werden nur eigene Einträge geändert.
 */
object Kalender {
    private const val NAME = "PrüfMal"
    const val MARKER = "#PrüfMal"
    const val EIGENER = -1L

    data class Info(val id: Long, val name: String, val konto: String)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("kalender", Context.MODE_PRIVATE)

    fun hatRecht(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun eingeschaltet(ctx: Context): Boolean = prefs(ctx).getBoolean("aktiv", false)
    fun aktiv(ctx: Context): Boolean = eingeschaltet(ctx) && hatRecht(ctx)
    fun zielId(ctx: Context): Long = prefs(ctx).getLong("ziel", EIGENER)

    fun setzen(ctx: Context, aktiv: Boolean, ziel: Long) {
        prefs(ctx).edit().putBoolean("aktiv", aktiv).putLong("ziel", ziel).apply()
    }

    fun beschreibbare(ctx: Context): List<Info> {
        if (!hatRecht(ctx)) return emptyList()
        val res = mutableListOf<Info>()
        val spalten = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.ACCOUNT_TYPE
        )
        try {
            ctx.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, spalten, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val zugriff = c.getInt(3)
                    val eigen = c.getString(4) == CalendarContract.ACCOUNT_TYPE_LOCAL && c.getString(1) == NAME
                    if (zugriff >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR && !eigen) {
                        res += Info(c.getLong(0), c.getString(1) ?: "Kalender", c.getString(2) ?: "")
                    }
                }
            }
        } catch (_: Exception) {}
        return res.sortedWith(compareBy({ it.konto }, { it.name }))
    }

    private fun syncAdapterUri(basis: Uri): Uri = basis.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, NAME)
        .appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun eigenerKalender(ctx: Context, erstellen: Boolean): Long? {
        val sel = "${CalendarContract.Calendars.ACCOUNT_TYPE}=? AND ${CalendarContract.Calendars.NAME}=?"
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars._ID), sel,
            arrayOf(CalendarContract.ACCOUNT_TYPE_LOCAL, NAME), null
        )?.use { c -> if (c.moveToFirst()) return c.getLong(0) }
        if (!erstellen) return null
        val v = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, NAME)
            put(CalendarContract.Calendars.CALENDAR_COLOR, 0xFF2F5D8C.toInt())   // Stahlblau (Akzent Design 2.0)
            put(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.CAL_ACCESS_OWNER)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, NAME)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, "UTC")
        }
        val uri = ctx.contentResolver.insert(syncAdapterUri(CalendarContract.Calendars.CONTENT_URI), v) ?: return null
        return uri.lastPathSegment?.toLongOrNull()
    }

    private fun eintraegeLoeschen(ctx: Context, kalender: Long) {
        ctx.contentResolver.delete(
            CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events.CALENDAR_ID}=? AND ${CalendarContract.Events.DESCRIPTION} LIKE ?",
            arrayOf(kalender.toString(), "%$MARKER%")
        )
    }

    /** Kalender komplett neu befüllen (nur eigene Einträge) */
    fun abgleichen(ctx: Context, termine: List<Termin>) {
        if (!aktiv(ctx)) return
        try {
            val ziel = zielId(ctx)
            val k = if (ziel == EIGENER) eigenerKalender(ctx, true) ?: return else ziel
            eintraegeLoeschen(ctx, k)
            for (t in termine) {
                val tag = LocalDate.of(t.monat.year, t.monat.month, 1)
                val start = tag.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
                val ende = tag.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
                val v = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, k)
                    put(CalendarContract.Events.TITLE, "${t.art.bereich}: ${t.titel} (${t.lagerort})")
                    put(
                        CalendarContract.Events.DESCRIPTION,
                        listOf(t.detail, "Fällig ${t.monat.short}", "Eingetragen von PrüfMal $MARKER").filter { it.isNotEmpty() }.joinToString("\n")
                    )
                    put(CalendarContract.Events.DTSTART, start)
                    put(CalendarContract.Events.DTEND, ende)
                    put(CalendarContract.Events.ALL_DAY, 1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                }
                ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v)
            }
        } catch (_: Exception) {}
    }

    /** Eigener Kalender → löschen; fremder Kalender → nur eigene Einträge löschen */
    fun entfernen(ctx: Context, ziel: Long) {
        if (!hatRecht(ctx)) return
        try {
            if (ziel == EIGENER) {
                val k = eigenerKalender(ctx, false) ?: return
                val uri = syncAdapterUri(CalendarContract.Calendars.CONTENT_URI).buildUpon().appendPath(k.toString()).build()
                ctx.contentResolver.delete(uri, null, null)
            } else {
                eintraegeLoeschen(ctx, ziel)
            }
        } catch (_: Exception) {}
    }
}
