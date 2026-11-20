package de.lemke.pruefmal

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Erinnerungen wie in der iOS-App: am 1. des Vormonats (außer monatliche Fristen) und am 1. des
 * Fälligkeitsmonats ab 9:00. Ein täglicher Hintergrund-Job (ca. 9 Uhr) prüft, was fällig ist.
 */
object Erinnerungen {
    private const val KANAL = "fristen"

    // Einstellbar (pro Gerät): bis zu 3 × „… Monate vorher“ (-1 aus, 0 Fälligkeitsmonat), Tag im Monat, Uhrzeit
    data class Einstellung(val vor: List<Int> = listOf(1, 0, -1), val tag: Int = 1, val stunde: Int = 9, val minute: Int = 0) {
        val aktiv: List<Int> get() = vor.filter { it >= 0 }.distinct().sortedDescending()
        val uhrzeit: String get() = "%d:%02d".format(stunde, minute)
        val zusammenfassung: String get() =
            if (aktiv.isEmpty()) "aus" else aktiv.joinToString(" + ") { if (it == 0) "Fälligkeit" else "−$it Mon." } + " · $tag., $uhrzeit"
    }
    @Volatile var einstellung = Einstellung()
        private set

    fun laden(ctx: Context) {
        val p = ctx.getSharedPreferences("erinnerungen", Context.MODE_PRIVATE)
        einstellung = Einstellung(listOf(p.getInt("e1", 1), p.getInt("e2", 0), p.getInt("e3", -1)),
            p.getInt("tag", 1).coerceIn(1, 28), p.getInt("stunde", 9), p.getInt("minute", 0))
    }

    fun speichern(ctx: Context, e: Einstellung) {
        ctx.getSharedPreferences("erinnerungen", Context.MODE_PRIVATE).edit()
            .putInt("e1", e.vor.getOrElse(0) { -1 }).putInt("e2", e.vor.getOrElse(1) { -1 }).putInt("e3", e.vor.getOrElse(2) { -1 })
            .putInt("tag", e.tag).putInt("stunde", e.stunde).putInt("minute", e.minute).apply()
        einstellung = e
        einplanen(ctx, neu = true)
    }

    fun wannText(vor: Int): String = when (vor) { 0 -> "jetzt"; 1 -> "nächsten Monat"; else -> "in $vor Monaten" }

    fun kanalAnlegen(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val k = NotificationChannel(KANAL, "Prüffristen", NotificationManager.IMPORTANCE_DEFAULT)
            k.description = "Erinnerungen an Prüftermine"
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(k)
        }
    }

    /** Täglichen Job einplanen (startet am nächsten 9:00) */
    fun einplanen(ctx: Context, neu: Boolean = false) {
        kanalAnlegen(ctx)
        laden(ctx)
        val jetzt = LocalDateTime.now()
        var ziel = jetzt.toLocalDate().atTime(einstellung.stunde, einstellung.minute)
        if (!ziel.isAfter(jetzt)) ziel = ziel.plusDays(1)
        val verzoegerung = Duration.between(jetzt, ziel).toMinutes()
        val auftrag = PeriodicWorkRequestBuilder<ErinnerungsWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(verzoegerung, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("erinnerungen", if (neu) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP, auftrag)
    }

    fun darf(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Aus der App heraus (nach Änderungen / beim Start) */
    fun jetztPruefen(ctx: Context) {
        val f = File(ctx.filesDir, "kalmat.json")
        if (!f.exists()) return
        val d = try { DatenJson.lesen(f.readText()) } catch (e: Exception) { return }
        pruefen(ctx, d)
    }

    /** Erinnerungstermine eines Termins (Monat + ob Vorwarnung) */
    /** Erinnerungstermine eines Termins: (Monat der Erinnerung, Monate vorher) */
    fun termine(t: Termin): List<Pair<YM, Int>> =
        einstellung.aktiv.filter { t.mitVorlauf || it == 0 }.map { v -> t.monat.adding(-v) to v }

    fun pruefen(ctx: Context, d: Daten) {
        if (!darf(ctx)) return
        kanalAnlegen(ctx)
        laden(ctx)
        val e = einstellung
        val prefs = ctx.getSharedPreferences("erinnerungen", Context.MODE_PRIVATE)
        val gesendet = (prefs.getStringSet("gesendet", emptySet()) ?: emptySet()).toMutableSet()
        val heute = LocalDate.now()
        val vorZeit = LocalTime.now().isBefore(LocalTime.of(e.stunde, e.minute))
        var neu = false

        for (t in d.termine(null)) {
            for ((monat, vor) in termine(t)) try {
                val vorwarnung = vor > 0
                val tag = LocalDate.of(monat.year, monat.month, e.tag)
                if (heute.isBefore(tag)) continue
                if (tag == heute && vorZeit) continue
                if (ChronoUnit.DAYS.between(tag, heute) > 6) continue          // ältere nicht nachholen
                val schluessel = "${t.id}-${monat.year}-${monat.month}-v$vor"
                if (schluessel in gesendet) continue

                val titel = when (t.art) {
                    Art.KALMAT -> if (vorwarnung) "Kal.-Mat ${wannText(vor)} fällig – abgeben (${t.lagerort})" else "Kal.-Mat jetzt fällig (${t.lagerort})"
                    Art.FEUER -> "Feuerlöscher ${wannText(vor)} prüfen (${t.lagerort})"
                    Art.FRIST -> "${wannText(vor).replaceFirstChar { it.uppercase() }} fällig: ${t.titel}"
                    Art.PRUEFUNG -> "${t.detail.ifEmpty { "Prüfung" }} ${wannText(vor)} fällig (${t.lagerort})"
                }
                val text = listOf(t.titel, "Prüfung ${t.monat.short}", t.detail).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
                senden(ctx, schluessel.hashCode(), titel, text)
                gesendet += schluessel
                neu = true
            } catch (ex: Exception) {
                // ein fehlerhafter Termin darf die übrigen Erinnerungen nicht verhindern
            }
        }
        if (neu) prefs.edit().putStringSet("gesendet", gesendet.toList().takeLast(500).toSet()).apply()
    }

    private fun senden(ctx: Context, id: Int, titel: String, text: String) {
        val oeffnen = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, KANAL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(titel)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(oeffnen)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {}
    }

    /** Für die Anzeige im Bearbeiten-Fenster */
    fun beschreibung(t: Termin?): String {
        if (t == null) return "Ohne nächstes Prüfdatum gibt es keine Erinnerung."
        val heute = LocalDate.now()
        val e = einstellung
        val kommende = try {
            termine(t).map { (m, v) -> LocalDate.of(m.year, m.month, e.tag) to v }.filter { !it.first.isBefore(heute) }
        } catch (ex: Exception) { emptyList() }
        if (kommende.isEmpty()) return "Bereits fällig/überfällig – keine weitere Erinnerung geplant."
        return "Erinnerung: " + kommende.joinToString(" und ") { (tag, v) ->
            "%02d.%02d.%02d ${e.uhrzeit}".format(tag.dayOfMonth, tag.monthValue, tag.year % 100) + if (v > 0) " ($v Mon. vorher)" else " (Fälligkeitsmonat)"
        }
    }
}

class ErinnerungsWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Erinnerungen.jetztPruefen(applicationContext)
        return Result.success()
    }
}
