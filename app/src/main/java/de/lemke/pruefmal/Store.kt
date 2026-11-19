package de.lemke.pruefmal

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Zentrale Datenhaltung: lokal speichern, Erinnerungen, Kalender, Abgleich */
class Store private constructor(private val ctx: Context) {

    var daten by mutableStateOf(Daten())
        private set
    var fotoVersion by mutableIntStateOf(0)
        private set
    var syncStatus by mutableStateOf<String?>(null)

    private val datei = File(ctx.filesDir, "kalmat.json")
    private val haupt = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("pruefmal", Context.MODE_PRIVATE)

    init {
        daten = laden(ctx)
    }

    companion object {
        @Volatile private var instanz: Store? = null

        fun get(ctx: Context): Store =
            instanz ?: synchronized(this) { instanz ?: Store(ctx.applicationContext).also { instanz = it } }

        /** Auch für den Erinnerungs-Worker (ohne Oberfläche) */
        fun laden(ctx: Context): Daten {
            val f = File(ctx.filesDir, "kalmat.json")
            if (!f.exists()) return Daten()
            return try {
                DatenJson.lesen(f.readText())
            } catch (e: Exception) {
                // nicht lesbar → NICHT überschreiben, sondern sichern
                val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY).format(Date())
                f.renameTo(File(ctx.filesDir, "kalmat_defekt_$ts.json"))
                Daten()
            }
        }

        fun uhrzeit(): String = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(Date())
    }

    private fun lokalSchreiben() {
        val tmp = File(ctx.filesDir, "kalmat.json.tmp")
        tmp.writeText(DatenJson.schreiben(daten))
        if (!tmp.renameTo(datei)) {
            datei.writeText(tmp.readText())
            tmp.delete()
        }
    }

    /** Jede Änderung: Stand stempeln, speichern, Kalender + Abgleich aktualisieren */
    private fun aendern(neu: Daten) {
        daten = neu.copy(stand = System.currentTimeMillis())
        lokalSchreiben()
        nebenwirkungen(hochladen = true)
    }

    private fun nebenwirkungen(hochladen: Boolean) {
        val stand = daten
        thread {
            Erinnerungen.jetztPruefen(ctx)
            if (Kalender.aktiv(ctx)) Kalender.abgleichen(ctx, stand.termine(null))
            if (hochladen && Sync.aktiv(ctx)) {
                Sync.schreiben(ctx, DatenJson.schreiben(stand))
                haupt.post { syncStatus = "Hochgeladen ${uhrzeit()}" }
            }
        }
    }

    // MARK: Kal-Mat
    fun speichern(g: Geraet) {
        val l = daten.geraete.toMutableList()
        val i = l.indexOfFirst { it.id == g.id }
        if (i >= 0) l[i] = g else l += g
        aendern(daten.copy(geraete = l))
    }

    fun loeschen(g: Geraet) {
        Fotos.loeschen(ctx, g.id)
        fotoGeaendert()
        aendern(daten.copy(geraete = daten.geraete.filter { it.id != g.id }))
    }

    fun fotoGeaendert() {
        fotoVersion++
    }

    // MARK: Feuerlöscher
    fun feuerSpeichern(f: Feuerloescher) {
        val l = daten.feuerloescher.toMutableList()
        val i = l.indexOfFirst { it.id == f.id }
        if (i >= 0) l[i] = f else l += f
        aendern(daten.copy(feuerloescher = l))
    }

    fun feuerLoeschen(f: Feuerloescher) =
        aendern(daten.copy(feuerloescher = daten.feuerloescher.filter { it.id != f.id }))

    // MARK: Fahrzeuge
    fun fahrzeugSpeichern(f: Fahrzeug) {
        val l = daten.fahrzeuge.toMutableList()
        val i = l.indexOfFirst { it.id == f.id }
        if (i >= 0) l[i] = f else l += f
        aendern(daten.copy(fahrzeuge = l))
    }

    fun fahrzeugLoeschen(f: Fahrzeug) {
        Fotos.loeschen(ctx, f.id)
        fotoGeaendert()
        aendern(daten.copy(fahrzeuge = daten.fahrzeuge.filter { it.id != f.id }))
    }

    fun fristSpeichern(fahrzeugId: String, f: Frist) {
        val frist = if (f.abgegebenAm == null) f.copy(abgabeLat = null, abgabeLon = null) else f
        val l = daten.fahrzeuge.map { fz ->
            if (fz.id != fahrzeugId) fz
            else {
                val alt = fz.fristen.firstOrNull { it.id == frist.id }
                val neu = frist.letzte
                val stufe = Frist.fStufe(frist.id)
                fz.copy(fristen = fz.fristen.map { u ->
                    val s = Frist.fStufe(u.id)
                    when {
                        u.id == frist.id -> frist
                        // F4 schließt F3, F2, F1 ein; F3 → F2, F1; F2 → F1
                        neu != null && neu != alt?.letzte && stufe != null && s != null && s < stufe &&
                            (u.letzte == null || u.letzte < neu) ->
                            u.copy(letzte = neu, naechste = neu.adding(u.intervall), eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
                        // dasselbe nach Betriebsstunden
                        fz.zaehltStunden(frist) && fz.zaehltStunden(u) && frist.letzteStunden != null &&
                            frist.letzteStunden != alt?.letzteStunden && stufe != null && s != null && s < stufe &&
                            (u.letzteStunden == null || u.letzteStunden < frist.letzteStunden) ->
                            u.copy(letzteStunden = frist.letzteStunden,
                                naechsteStunden = u.stundenIntervall?.let { frist.letzteStunden + it } ?: u.naechsteStunden,
                                eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
                        else -> u
                    }
                })
            }
        }
        aendern(daten.copy(fahrzeuge = l))
    }

    /** Stundenzähler eines Fahrzeugs eintragen */
    fun stundenSetzen(fahrzeugId: String, stand: Double) {
        aendern(daten.copy(fahrzeuge = daten.fahrzeuge.map {
            if (it.id == fahrzeugId) it.copy(stundenStand = stand, stundenDatum = System.currentTimeMillis()) else it
        }))
    }

    // MARK: Sonstige Prüfungen
    fun pruefungSpeichern(p: Pruefung) {
        val l = daten.pruefungen.toMutableList()
        val i = l.indexOfFirst { it.id == p.id }
        if (i >= 0) l[i] = p else l += p
        aendern(daten.copy(pruefungen = l))
    }

    fun pruefungLoeschen(p: Pruefung) {
        Fotos.loeschen(ctx, p.id)
        fotoGeaendert()
        aendern(daten.copy(pruefungen = daten.pruefungen.filter { it.id != p.id }))
    }

    val pruefArten: List<String> get() = daten.pruefungen.map { it.art.trim() }.filter { it.isNotEmpty() }.distinct().sorted()

    // MARK: Backup
    /** Stand aus Backup übernehmen – wird neu gestempelt und an die anderen Geräte verteilt */
    fun wiederherstellen(d: Daten) {
        aendern(d.copy(fahrzeuge = d.fahrzeuge.map { it.ergaenzt() }))
        if (Sync.aktiv(ctx)) thread {
            Sync.fotosHolen(ctx, d.fotoIds)
            haupt.post { fotoGeaendert() }
        }
    }

    // MARK: Lagerorte
    fun ortAnlegen(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || daten.lagerorte.any { it.equals(n, ignoreCase = true) }) return false
        aendern(daten.copy(lagerorte = daten.lagerorte + n))
        return true
    }

    fun ortIstLeer(ort: String): Boolean =
        daten.geraete.none { it.lagerort == ort } && daten.fahrzeuge.none { it.lagerort == ort } &&
            daten.feuerloescher.none { it.lagerort == ort } &&
            daten.pruefungen.none { it.lagerort == ort }

    fun ortLoeschen(ort: String) = aendern(daten.copy(lagerorte = daten.lagerorte - ort))

    // MARK: Import
    val letzterImportAnzahl: Int
        get() = prefs.getStringSet("letzterImport", emptySet())?.size ?: 0

    fun importieren(ort: String, geraete: List<Geraet>, feuer: List<Feuerloescher>, fahrzeug: Fahrzeug?) {
        var d = daten
        if (d.lagerorte.none { it == ort }) d = d.copy(lagerorte = d.lagerorte + ort)
        val ids = mutableSetOf<String>()
        if (geraete.isNotEmpty()) {
            d = d.copy(geraete = d.geraete + geraete)
            ids += geraete.map { "g:" + it.id }
        }
        if (feuer.isNotEmpty()) {
            d = d.copy(feuerloescher = d.feuerloescher + feuer)
            ids += feuer.map { "f:" + it.id }
        }
        if (fahrzeug != null) {
            val i = d.fahrzeuge.indexOfFirst { it.id == fahrzeug.id }
            d = if (i >= 0) d.copy(fahrzeuge = d.fahrzeuge.toMutableList().also { it[i] = fahrzeug })
            else {
                ids += "v:" + fahrzeug.id
                d.copy(fahrzeuge = d.fahrzeuge + fahrzeug)
            }
        }
        prefs.edit().putStringSet("letzterImport", ids).apply()
        aendern(d)
    }

    fun importRueckgaengig() {
        val ids = prefs.getStringSet("letzterImport", emptySet()) ?: emptySet()
        if (ids.isEmpty()) return
        daten.geraete.filter { ids.contains("g:" + it.id) }.forEach { Fotos.loeschen(ctx, it.id) }
        aendern(
            daten.copy(
                geraete = daten.geraete.filter { !ids.contains("g:" + it.id) },
                feuerloescher = daten.feuerloescher.filter { !ids.contains("f:" + it.id) },
                pruefungen = daten.pruefungen.filter { !ids.contains("p:" + it.id) },
                fahrzeuge = daten.fahrzeuge.filter { !ids.contains("v:" + it.id) }
            )
        )
        prefs.edit().remove("letzterImport").apply()
    }

    // MARK: Abgleich über gemeinsamen Ordner (OneDrive / Google Drive / …)

    /** Normaler Abgleich beim Öffnen der App: neuerer Stand gewinnt */
    fun abgleichen() {
        if (!Sync.aktiv(ctx)) return
        thread {
            val text = Sync.lesen(ctx)
            val lokal = daten
            if (text == null) {
                Sync.schreiben(ctx, DatenJson.schreiben(lokal))
                Sync.alleFotosHochladen(ctx, lokal.fotoIds)
                haupt.post { syncStatus = "Hochgeladen ${uhrzeit()}" }
                return@thread
            }
            val fremd = try { DatenJson.lesen(text) } catch (e: Exception) { null }
            when {
                fremd == null -> haupt.post { syncStatus = "Datei im Ordner ist nicht lesbar" }
                fremd.stand > lokal.stand -> {
                    Sync.fotosHolen(ctx, fremd.fotoIds)
                    haupt.post { uebernehmen(fremd) }
                }
                fremd.stand < lokal.stand -> {
                    Sync.schreiben(ctx, DatenJson.schreiben(lokal))
                    haupt.post { syncStatus = "Hochgeladen ${uhrzeit()}" }
                }
                else -> haupt.post { syncStatus = "Aktuell ${uhrzeit()}" }
            }
        }
    }

    fun syncHatDaten(): Boolean = Sync.lesen(ctx) != null

    fun syncUebernehmen() {
        thread {
            val text = Sync.lesen(ctx) ?: return@thread
            val fremd = try { DatenJson.lesen(text) } catch (e: Exception) { return@thread }
            Sync.fotosHolen(ctx, fremd.fotoIds)
            haupt.post { uebernehmen(fremd) }
        }
    }

    fun syncHochladen() {
        daten = daten.copy(stand = System.currentTimeMillis())
        lokalSchreiben()
        val stand = daten
        thread {
            Sync.schreiben(ctx, DatenJson.schreiben(stand))
            Sync.alleFotosHochladen(ctx, stand.fotoIds)
            haupt.post { syncStatus = "Hochgeladen ${uhrzeit()}" }
        }
    }

    /** Fremden Stand übernehmen – NICHT neu stempeln, sonst schreiben sich die Geräte gegenseitig hin und her */
    private fun uebernehmen(d: Daten) {
        daten = d
        lokalSchreiben()
        fotoGeaendert()
        nebenwirkungen(hochladen = false)
        syncStatus = "Übernommen ${uhrzeit()}"
    }
}
