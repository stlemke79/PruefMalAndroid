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

    fun kanalAnlegen(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val k = NotificationChannel(KANAL, "Prüffristen", NotificationManager.IMPORTANCE_DEFAULT)
            k.description = "Erinnerungen an Prüftermine"
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(k)
        }
    }

    /** Täglichen Job einplanen (startet am nächsten 9:00) */
    fun einplanen(ctx: Context) {
        kanalAnlegen(ctx)
        val jetzt = LocalDateTime.now()
        var ziel = jetzt.toLocalDate().atTime(9, 0)
        if (!ziel.isAfter(jetzt)) ziel = ziel.plusDays(1)
        val verzoegerung = Duration.between(jetzt, ziel).toMinutes()
        val auftrag = PeriodicWorkRequestBuilder<ErinnerungsWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(verzoegerung, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("erinnerungen", ExistingPeriodicWorkPolicy.KEEP, auftrag)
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
    fun termine(t: Termin): List<Pair<YM, Boolean>> =
        (if (t.mitVorlauf) listOf(true, false) else listOf(false)).map { v -> (if (v) t.monat.adding(-1) else t.monat) to v }

    fun pruefen(ctx: Context, d: Daten) {
        if (!darf(ctx)) return
        kanalAnlegen(ctx)
        val prefs = ctx.getSharedPreferences("erinnerungen", Context.MODE_PRIVATE)
        val gesendet = (prefs.getStringSet("gesendet", emptySet()) ?: emptySet()).toMutableSet()
        val heute = LocalDate.now()
        val vorNeun = LocalTime.now().isBefore(LocalTime.of(9, 0))
        var neu = false

        for (t in d.termine(null)) {
            for ((monat, vorwarnung) in termine(t)) {
                val tag = LocalDate.of(monat.year, monat.month, 1)
                if (heute.isBefore(tag)) continue
                if (tag == heute && vorNeun) continue
                if (ChronoUnit.DAYS.between(tag, heute) > 6) continue          // ältere nicht nachholen
                val schluessel = "${t.id}-${monat.year}-${monat.month}-$vorwarnung"
                if (schluessel in gesendet) continue

                val titel = when (t.art) {
                    Art.KALMAT -> if (vorwarnung) "Kal.-Mat abgeben (${t.lagerort})" else "Kal.-Mat jetzt fällig (${t.lagerort})"
                    Art.FEUER -> if (vorwarnung) "Feuerlöscher nächsten Monat prüfen (${t.lagerort})" else "Feuerlöscher jetzt prüfen (${t.lagerort})"
                    Art.FRIST -> if (vorwarnung) "Nächsten Monat fällig: ${t.titel}" else "Jetzt fällig: ${t.titel}"
                    Art.PRUEFUNG -> "${t.detail.ifEmpty { "Prüfung" }} ${if (vorwarnung) "nächsten Monat" else "jetzt"} fällig (${t.lagerort})"
                }
                val text = listOf(t.titel, "Prüfung ${t.monat.short}", t.detail).filter { it.isNotEmpty() }.distinct().joinToString(" · ")
                senden(ctx, schluessel.hashCode(), titel, text)
                gesendet += schluessel
                neu = true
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
        val kommende = termine(t).map { (m, v) -> LocalDate.of(m.year, m.month, 1) to v }.filter { !it.first.isBefore(heute) }
        if (kommende.isEmpty()) return "Bereits fällig/überfällig – keine weitere Erinnerung geplant."
        return "Erinnerung: " + kommende.joinToString(" und ") { (tag, v) ->
            "%02d.%02d.%02d 9:00".format(tag.dayOfMonth, tag.monthValue, tag.year % 100) + if (v) " (1 Monat vorher)" else " (Fälligkeitsmonat)"
        }
    }
}

class ErinnerungsWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Erinnerungen.jetztPruefen(applicationContext)
        return Result.success()
    }
}
