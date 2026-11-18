package de.lemke.pruefmal

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Monats-Backup wie in der iOS-App: am letzten Tag des Monats ab 20:00 (oder später nachgeholt).
 * Liegt im Abgleich-Ordner unter „Backups“ und zusätzlich in der App. Hat ein anderes Gerät das
 * Backup für den Monat schon erstellt, wird keins doppelt angelegt.
 */
object Backup {
    const val UNTERORDNER = "Backups"
    private const val BEHALTEN = 36
    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

    data class Info(val name: String, val erstellt: Long, val geraet: String, val automatisch: Boolean, val imOrdner: Boolean,
                    val datei: File?, val uri: Uri?)

    val geraetName: String get() = Build.MODEL ?: "Android"

    private fun lokalerOrdner(ctx: Context) = File(ctx.filesDir, UNTERORDNER).apply { mkdirs() }

    fun termin(m: YM): LocalDateTime = LocalDate.of(m.year, m.month, 1).plusMonths(1).minusDays(1).atTime(20, 0)

    fun faelligerMonat(jetzt: LocalDateTime = LocalDateTime.now()): YM {
        val m = YM.now()
        return if (!jetzt.isBefore(termin(m))) m else m.adding(-1)
    }

    fun naechsterTermin(jetzt: LocalDateTime = LocalDateTime.now()): LocalDateTime {
        val t = termin(YM.now())
        return if (t.isAfter(jetzt)) t else termin(YM.now().adding(1))
    }

    fun autoName(m: YM) = "PruefMal-Backup_%04d-%02d.json".format(m.year, m.month)

    // MARK: Einplanen (täglich gegen 20:05 prüfen)

    fun einplanen(ctx: Context) {
        val jetzt = LocalDateTime.now()
        var ziel = jetzt.toLocalDate().atTime(20, 5)
        if (!ziel.isAfter(jetzt)) ziel = ziel.plusDays(1)
        val auftrag = PeriodicWorkRequestBuilder<BackupWorker>(1, java.util.concurrent.TimeUnit.DAYS)
            .setInitialDelay(Duration.between(jetzt, ziel).toMinutes(), java.util.concurrent.TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("backup", ExistingPeriodicWorkPolicy.KEEP, auftrag)
    }

    // MARK: Lesen / Schreiben

    private fun verpacken(d: Daten, automatisch: Boolean): String = JSONObject().apply {
        put("app", "PrüfMal")
        put("erstellt", OffsetDateTime.now().format(ISO))
        put("geraet", geraetName)
        put("automatisch", automatisch)
        put("daten", JSONObject(DatenJson.schreiben(d)))
    }.toString(2)

    private fun kopf(name: String, text: String?, imOrdner: Boolean, datei: File?, uri: Uri?): Info? {
        if (text == null) return null
        return try {
            val o = JSONObject(text)
            if (!o.has("daten")) return null
            val erstellt = try { OffsetDateTime.parse(o.optString("erstellt")).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
            Info(name, erstellt, o.optString("geraet", "?"), o.optBoolean("automatisch", false), imOrdner, datei, uri)
        } catch (e: Exception) { null }
    }

    private fun istBackup(n: String) = n.startsWith("PruefMal-Backup_") && n.endsWith(".json")

    /** Alle Backups, neueste zuerst (Abgleich-Ordner + nur lokal vorhandene) */
    fun liste(ctx: Context): List<Info> {
        val res = mutableListOf<Info>()
        if (Sync.aktiv(ctx)) {
            Sync.unterordnerDateien(ctx, UNTERORDNER).filter { istBackup(it.first) }.forEach { (n, u) ->
                kopf(n, Sync.textLesen(ctx, u), true, null, u)?.let { res += it }
            }
        }
        val namen = res.map { it.name }.toSet()
        lokalerOrdner(ctx).listFiles()?.filter { istBackup(it.name) && it.name !in namen }?.forEach { f ->
            kopf(f.name, try { f.readText() } catch (e: Exception) { null }, false, f, null)?.let { res += it }
        }
        return res.sortedByDescending { it.erstellt }
    }

    fun inhalt(ctx: Context, b: Info): Daten? {
        val text = b.uri?.let { Sync.textLesen(ctx, it) } ?: b.datei?.let { try { it.readText() } catch (e: Exception) { null } } ?: return null
        return try { DatenJson.lesen(JSONObject(text).getJSONObject("daten").toString()) } catch (e: Exception) { null }
    }

    private fun aufraeumen(ctx: Context) {
        lokalerOrdner(ctx).listFiles()?.filter { istBackup(it.name) }?.sortedByDescending { it.name }?.drop(BEHALTEN)?.forEach { it.delete() }
        if (Sync.aktiv(ctx)) {
            Sync.unterordnerDateien(ctx, UNTERORDNER).filter { istBackup(it.first) }.sortedByDescending { it.first }
                .drop(BEHALTEN).forEach { Sync.loeschen(ctx, it.second) }
        }
    }

    /** Schreibt das Backup lokal und in den Abgleich-Ordner; true = erfolgreich */
    fun erstellen(ctx: Context, d: Daten, automatisch: Boolean, monat: YM? = null): Boolean {
        val name = if (automatisch) autoName(monat ?: faelligerMonat())
        else "PruefMal-Backup_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmm")) + "_manuell.json"
        val text = verpacken(d, automatisch)
        return try {
            File(lokalerOrdner(ctx), name).writeText(text)
            if (Sync.aktiv(ctx)) Sync.unterordnerSchreiben(ctx, UNTERORDNER, name, text)
            aufraeumen(ctx)
            true
        } catch (e: Exception) { false }
    }

    /** Automatik (Hintergrund oder App-Start): fälliges Monats-Backup anlegen, falls es noch keins gibt */
    fun pruefen(ctx: Context) {
        val lokal = try {
            File(ctx.filesDir, "kalmat.json").takeIf { it.exists() }?.let { DatenJson.lesen(it.readText()) }
        } catch (e: Exception) { null }
        // neuesten Stand nehmen (evtl. hat ein anderes Gerät inzwischen geändert)
        val fremd = Sync.lesen(ctx)?.let { try { DatenJson.lesen(it) } catch (e: Exception) { null } }
        val d = listOfNotNull(lokal, fremd).maxByOrNull { it.stand } ?: return
        if (d.lagerorte.isEmpty() && d.geraete.isEmpty()) return

        val m = faelligerMonat()
        val name = autoName(m)
        val vorhanden = if (Sync.aktiv(ctx)) Sync.unterordnerDateien(ctx, UNTERORDNER).any { it.first == name }
        else File(lokalerOrdner(ctx), name).exists()
        if (!vorhanden) erstellen(ctx, d, automatisch = true, monat = m)
    }
}

class BackupWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        Backup.pruefen(applicationContext)
        return Result.success()
    }
}
