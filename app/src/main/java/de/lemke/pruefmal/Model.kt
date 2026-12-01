package de.lemke.pruefmal

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

// ---------------------------------------------------------------------------------------------
// Datenmodell – identisch zum iOS-Format (PruefMal-Daten.json), damit beide Apps dieselbe
// Datei lesen und schreiben können.
// ---------------------------------------------------------------------------------------------

/** Monat + Jahr (Prüfdaten sind monatsgenau) */
data class YM(val year: Int, val month: Int) : Comparable<YM> {
    val index: Int get() = year * 12 + month - 1
    fun adding(monate: Int): YM = fromIndex(index + monate)

    /** z. B. „04/27“ */
    val short: String get() = String.format(Locale.GERMANY, "%02d/%02d", month, year % 100)

    override fun compareTo(other: YM): Int = index.compareTo(other.index)

    companion object {
        fun fromIndex(i: Int) = YM(Math.floorDiv(i, 12), Math.floorMod(i, 12) + 1)
        fun now(): YM {
            val d = LocalDate.now()
            return YM(d.year, d.monthValue)
        }
    }
}

enum class Status { ABGEGEBEN, UEBERFAELLIG, FAELLIG, OK, KEIN_DATUM }

/** Status aus nächstem Prüfmonat; vorlauf = wie viele Monate vorher „fällig“ angezeigt wird */
fun fristStatus(naechste: YM?, vorlauf: Int = 1): Status {
    if (naechste == null) return Status.KEIN_DATUM
    val diff = naechste.index - YM.now().index
    return when {
        diff < 0 -> Status.UEBERFAELLIG
        diff <= vorlauf -> Status.FAELLIG
        else -> Status.OK
    }
}

fun neueId(): String = UUID.randomUUID().toString().uppercase()

/** Einmal angelegte, threadsichere Datumsformate (statt bei jedem Aufruf ein neues SimpleDateFormat) */
object Formate {
    val kurz: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy", Locale.GERMANY)
    val lang: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMANY)
    val tagMonat: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.", Locale.GERMANY)
    val uhrzeit: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.GERMANY)
    val tagUhrzeit: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM. HH:mm", Locale.GERMANY)
    val isoTag: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.GERMANY)
    val zeitstempel: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY)
    /** ICS-Zeitstempel in UTC */
    val icsUtc: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'", Locale.US).withZone(ZoneOffset.UTC)

    /** ms → Text in der Zeitzone des Geräts */
    fun text(f: DateTimeFormatter, ms: Long = System.currentTimeMillis()): String =
        f.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
}

fun fmtDatum(ms: Long, lang: Boolean = false): String = Formate.text(if (lang) Formate.lang else Formate.kurz, ms)

data class Geraet(
    val id: String = neueId(),
    val lagerort: String,
    val versorgNr: String = "",
    val serialNr: String = "",
    val equipmentNr: String = "",
    val materialtext: String = "",
    val menge: String = "1",
    val me: String = "EA",
    val letztePruefung: YM? = null,
    val naechstePruefung: YM? = null,
    val abgegebenAm: Long? = null,
    val bemerkung: String = "",
    val abgabeOrt: String = ""
) {
    val titel: String get() = materialtext.ifEmpty { "(ohne Text)" }
    val status: Status get() = if (abgegebenAm != null) Status.ABGEGEBEN else fristStatus(naechstePruefung)
    val istFaellig: Boolean get() = status == Status.UEBERFAELLIG || status == Status.FAELLIG
}

data class Frist(
    val id: String,
    val intervall: Int,
    val aktiv: Boolean = true,
    val letzte: YM? = null,
    val naechste: YM? = null,
    val eingesteuertAm: Long? = null,
    val abgegebenAm: Long? = null,
    val abgabeOrt: String = "",
    val abgabeLat: Double? = null,      // Standort bei Abgabe (nur Fahrzeug-Fristen)
    val abgabeLon: Double? = null,
    // Betriebsstunden (nur wenn das Fahrzeug Betriebsstunden führt)
    val nachStunden: Boolean = false,
    val stundenIntervall: Int? = null,
    val letzteStunden: Double? = null,
    val naechsteStunden: Double? = null
) {
    val vorlauf: Int get() = if (intervall > 1) 1 else 0
    val status: Status get() = if (abgegebenAm != null) Status.ABGEGEBEN else fristStatus(naechste, vorlauf)
    val istFaellig: Boolean get() = aktiv && (status == Status.UEBERFAELLIG || status == Status.FAELLIG)

    companion object {
        val standard = listOf(
            Frist("TMP", 24), Frist("UVV", 12), Frist("SP", 6),
            Frist("F1", 1), Frist("F2", 6), Frist("F3", 12), Frist("F4", 24), Frist("F5", 48), Frist("DGUV3", 12),
            Frist("CO", 12),   // CO-Prüfung
            Frist("HEFT", 6)   // Heftprüfung Gerätebegleitheft
        )

        /** Stufe der F-Fristen (F1 = 1 … F4 = 4); eine höhere schließt alle kleineren ein */
        fun fStufe(id: String): Int? =
            if (id.length == 2 && id[0] == 'F' && id[1] in '1'..'5') id[1] - '0' else null

        fun intervallText(m: Int): String = when (m) {
            1 -> "monatlich"
            6 -> "halbjährlich"
            12 -> "jährlich"
            24 -> "alle 2 Jahre"
            48 -> "alle 4 Jahre"
            else -> "alle $m Monate"
        }
    }
}

/** Wo steht ein Fahrzeug? Letzte Abgabe mit Ort – sonst am Lagerort */
data class FahrzeugStandort(
    val ort: String, val lat: Double?, val lon: Double?, val seit: Long?, val fristen: List<String>, val amLagerort: Boolean
) {
    val hatKoordinaten: Boolean get() = lat != null && lon != null
}

data class Fahrzeug(
    val id: String = neueId(),
    val lagerort: String,
    val name: String,
    val kennzeichen: String = "",
    val bemerkung: String = "",
    val fristen: List<Frist> = Frist.standard,
    val betriebsstunden: Boolean = false,
    val stundenStand: Double? = null,
    val stundenDatum: Long? = null,
    val stundenVorlauf: Int = 20
) {
    val faelligAnzahl: Int get() = fristen.count { istFaellig(it) }

    fun zaehltStunden(fr: Frist) = betriebsstunden && fr.nachStunden

    fun restStunden(fr: Frist): Double? {
        if (!zaehltStunden(fr)) return null
        val n = fr.naechsteStunden ?: return null
        val s = stundenStand ?: return null
        return n - s
    }

    /** Status einer Frist – nach Monaten oder nach Betriebsstunden */
    fun status(fr: Frist): Status {
        if (fr.abgegebenAm != null) return Status.ABGEGEBEN
        if (!zaehltStunden(fr)) return fr.status
        val rest = restStunden(fr) ?: return Status.KEIN_DATUM
        return when {
            rest <= 0 -> Status.UEBERFAELLIG
            rest <= stundenVorlauf -> Status.FAELLIG
            else -> Status.OK
        }
    }

    fun istFaellig(fr: Frist): Boolean = fr.aktiv && status(fr).let { it == Status.UEBERFAELLIG || it == Status.FAELLIG }

    /** Sortierschlüssel (Monatsindex); Stunden-Fristen nach Dringlichkeit */
    fun sortIndex(fr: Frist): Int {
        if (!zaehltStunden(fr)) return fr.naechste?.index ?: Int.MAX_VALUE
        return when (status(fr)) {
            Status.UEBERFAELLIG -> YM.now().index - 1
            Status.FAELLIG -> YM.now().index
            Status.OK -> YM.now().index + 6
            else -> Int.MAX_VALUE
        }
    }
    val anzeigeName: String get() = if (kennzeichen.isEmpty()) name else "$kennzeichen · $name"

    val standort: FahrzeugStandort
        get() {
            val abg = fristen.filter { it.aktiv && it.abgegebenAm != null }.sortedByDescending { it.abgegebenAm }
            val neu = abg.firstOrNull() ?: return FahrzeugStandort(lagerort, null, null, null, emptyList(), true)
            return FahrzeugStandort(neu.abgabeOrt.ifEmpty { "unbekannt" }, neu.abgabeLat, neu.abgabeLon, neu.abgegebenAm,
                abg.filter { it.abgabeOrt == neu.abgabeOrt }.map { it.id }, false)
        }

    /** Fehlende Standard-Fristen ergänzen und in Standard-Reihenfolge bringen */
    fun ergaenzt(): Fahrzeug {
        val neu = Frist.standard.map { std -> fristen.firstOrNull { it.id == std.id } ?: std }.toMutableList()
        neu += fristen.filter { fr -> Frist.standard.none { it.id == fr.id } }
        return copy(fristen = neu)
    }
}

data class Feuerloescher(
    val id: String = neueId(),
    val lagerort: String,
    val bezeichnung: String = "",
    val standort: String = "",
    val nummer: String = "",
    val letztePruefung: YM? = null,
    val bemerkung: String = "",
    val eingesteuertAm: Long? = null,
    val abgegebenAm: Long? = null,
    val abgabeOrt: String = ""
) {
    val naechstePruefung: YM? get() = letztePruefung?.adding(INTERVALL)
    val status: Status get() = if (abgegebenAm != null) Status.ABGEGEBEN else fristStatus(naechstePruefung)
    val istFaellig: Boolean get() = status == Status.UEBERFAELLIG || status == Status.FAELLIG
    val titel: String get() = bezeichnung.ifEmpty { "Feuerlöscher" }

    companion object { const val INTERVALL = 24 }
}

/** Sonstige Prüfung: frei wählbares Material, Art der Prüfung, Gültigkeit in Monaten */
data class Pruefung(
    val id: String = neueId(),
    val lagerort: String,
    val bezeichnung: String = "",
    val art: String = "",
    val letztePruefung: YM? = null,
    val naechstePruefung: YM? = null,
    val intervall: Int = 12,
    val bemerkung: String = "",
    val eingesteuertAm: Long? = null,
    val abgegebenAm: Long? = null,
    val abgabeOrt: String = ""
) {
    val status: Status get() = if (abgegebenAm != null) Status.ABGEGEBEN else fristStatus(naechstePruefung, if (intervall > 1) 1 else 0)
    val istFaellig: Boolean get() = status == Status.UEBERFAELLIG || status == Status.FAELLIG
    val titel: String get() = bezeichnung.ifEmpty { "Prüfung" }
}

data class Daten(
    val lagerorte: List<String> = emptyList(),
    val geraete: List<Geraet> = emptyList(),
    val fahrzeuge: List<Fahrzeug> = emptyList(),
    val feuerloescher: List<Feuerloescher> = emptyList(),
    val pruefungen: List<Pruefung> = emptyList(),
    /** Zeitpunkt der letzten Änderung (ms) – entscheidet beim Abgleich */
    val stand: Long = 0L
)

// ---------------------------------------------------------------------------------------------
// JSON im Swift-Format: Datum = Sekunden seit 01.01.2001 (Double), YM = {"year":…,"month":…}
// ---------------------------------------------------------------------------------------------

object DatenJson {
    private const val SWIFT_EPOCHE = 978_307_200.0

    private fun swiftZuMs(s: Double): Long = ((s + SWIFT_EPOCHE) * 1000.0).toLong()
    private fun msZuSwift(ms: Long): Double = ms / 1000.0 - SWIFT_EPOCHE

    private fun JSONObject.text(k: String, standard: String = ""): String =
        if (has(k) && !isNull(k)) optString(k, standard) else standard

    private fun JSONObject.ym(k: String): YM? {
        val o = optJSONObject(k) ?: return null
        return if (o.has("year") && o.has("month")) YM(o.getInt("year"), o.getInt("month")) else null
    }

    private fun JSONObject.datum(k: String): Long? =
        if (has(k) && !isNull(k)) swiftZuMs(getDouble(k)) else null

    private fun JSONObject.setzeYm(k: String, v: YM?) {
        if (v != null) put(k, JSONObject().put("year", v.year).put("month", v.month))
    }

    private fun JSONObject.setzeDatum(k: String, v: Long?) {
        if (v != null) put(k, msZuSwift(v))
    }

    private fun <T> JSONArray?.liste(f: (JSONObject) -> T): List<T> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { i -> optJSONObject(i)?.let(f) }
    }

    fun lesen(text: String): Daten {
        val o = JSONObject(text)
        val orte = o.optJSONArray("lagerorte")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return Daten(
            lagerorte = orte,
            geraete = o.optJSONArray("geraete").liste(::geraet),
            fahrzeuge = o.optJSONArray("fahrzeuge").liste(::fahrzeug).map { it.ergaenzt() },
            feuerloescher = o.optJSONArray("feuerloescher").liste(::feuer),
            pruefungen = o.optJSONArray("pruefungen").liste(::pruefung),
            stand = o.datum("stand") ?: 0L
        )
    }

    fun schreiben(d: Daten): String {
        val o = JSONObject()
        o.put("lagerorte", JSONArray(d.lagerorte))
        o.put("geraete", JSONArray().apply { d.geraete.forEach { put(geraet(it)) } })
        o.put("fahrzeuge", JSONArray().apply { d.fahrzeuge.forEach { put(fahrzeug(it)) } })
        o.put("feuerloescher", JSONArray().apply { d.feuerloescher.forEach { put(feuer(it)) } })
        o.put("pruefungen", JSONArray().apply { d.pruefungen.forEach { put(pruefung(it)) } })
        o.setzeDatum("stand", d.stand)
        return o.toString()
    }

    private fun pruefung(o: JSONObject) = Pruefung(
        id = o.text("id").ifEmpty { neueId() },
        lagerort = o.text("lagerort"),
        bezeichnung = o.text("bezeichnung"),
        art = o.text("art"),
        letztePruefung = o.ym("letztePruefung"),
        naechstePruefung = o.ym("naechstePruefung"),
        intervall = o.optInt("intervall", 12),
        bemerkung = o.text("bemerkung"),
        eingesteuertAm = o.datum("eingesteuertAm"),
        abgegebenAm = o.datum("abgegebenAm"),
        abgabeOrt = o.text("abgabeOrt")
    )

    private fun pruefung(p: Pruefung) = JSONObject().apply {
        put("id", p.id); put("lagerort", p.lagerort); put("bezeichnung", p.bezeichnung); put("art", p.art)
        setzeYm("letztePruefung", p.letztePruefung); setzeYm("naechstePruefung", p.naechstePruefung)
        put("intervall", p.intervall); put("bemerkung", p.bemerkung)
        setzeDatum("eingesteuertAm", p.eingesteuertAm); setzeDatum("abgegebenAm", p.abgegebenAm); put("abgabeOrt", p.abgabeOrt)
    }

    private fun geraet(o: JSONObject) = Geraet(
        id = o.text("id").ifEmpty { neueId() },
        lagerort = o.text("lagerort"),
        versorgNr = o.text("versorgNr"),
        serialNr = o.text("serialNr"),
        equipmentNr = o.text("equipmentNr"),
        materialtext = o.text("materialtext"),
        menge = o.text("menge", "1"),
        me = o.text("me", "EA"),
        letztePruefung = o.ym("letztePruefung"),
        naechstePruefung = o.ym("naechstePruefung"),
        abgegebenAm = o.datum("abgegebenAm"),
        bemerkung = o.text("bemerkung"),
        abgabeOrt = o.text("abgabeOrt")
    )

    private fun geraet(g: Geraet) = JSONObject().apply {
        put("id", g.id); put("lagerort", g.lagerort); put("versorgNr", g.versorgNr)
        put("serialNr", g.serialNr); put("equipmentNr", g.equipmentNr); put("materialtext", g.materialtext)
        put("menge", g.menge); put("me", g.me)
        setzeYm("letztePruefung", g.letztePruefung); setzeYm("naechstePruefung", g.naechstePruefung)
        setzeDatum("abgegebenAm", g.abgegebenAm)
        put("bemerkung", g.bemerkung); put("abgabeOrt", g.abgabeOrt)
    }

    private fun frist(o: JSONObject) = Frist(
        id = o.text("id"),
        intervall = o.optInt("intervall", 12),
        aktiv = if (o.has("aktiv")) o.optBoolean("aktiv", true) else true,
        letzte = o.ym("letzte"),
        naechste = o.ym("naechste"),
        eingesteuertAm = o.datum("eingesteuertAm"),
        abgegebenAm = o.datum("abgegebenAm"),
        abgabeOrt = o.text("abgabeOrt"),
        abgabeLat = if (o.has("abgabeLat") && !o.isNull("abgabeLat")) o.getDouble("abgabeLat") else null,
        abgabeLon = if (o.has("abgabeLon") && !o.isNull("abgabeLon")) o.getDouble("abgabeLon") else null,
        nachStunden = o.optBoolean("nachStunden", false),
        stundenIntervall = if (o.has("stundenIntervall") && !o.isNull("stundenIntervall")) o.getInt("stundenIntervall") else null,
        letzteStunden = if (o.has("letzteStunden") && !o.isNull("letzteStunden")) o.getDouble("letzteStunden") else null,
        naechsteStunden = if (o.has("naechsteStunden") && !o.isNull("naechsteStunden")) o.getDouble("naechsteStunden") else null
    )

    private fun frist(f: Frist) = JSONObject().apply {
        put("id", f.id); put("intervall", f.intervall); put("aktiv", f.aktiv)
        setzeYm("letzte", f.letzte); setzeYm("naechste", f.naechste)
        setzeDatum("eingesteuertAm", f.eingesteuertAm); setzeDatum("abgegebenAm", f.abgegebenAm)
        put("abgabeOrt", f.abgabeOrt)
        f.abgabeLat?.let { put("abgabeLat", it) }
        f.abgabeLon?.let { put("abgabeLon", it) }
        put("nachStunden", f.nachStunden)
        f.stundenIntervall?.let { put("stundenIntervall", it) }
        f.letzteStunden?.let { put("letzteStunden", it) }
        f.naechsteStunden?.let { put("naechsteStunden", it) }
    }

    private fun fahrzeug(o: JSONObject) = Fahrzeug(
        id = o.text("id").ifEmpty { neueId() },
        lagerort = o.text("lagerort"),
        name = o.text("name"),
        kennzeichen = o.text("kennzeichen"),
        bemerkung = o.text("bemerkung"),
        fristen = o.optJSONArray("fristen").liste(::frist),
        betriebsstunden = o.optBoolean("betriebsstunden", false),
        stundenStand = if (o.has("stundenStand") && !o.isNull("stundenStand")) o.getDouble("stundenStand") else null,
        stundenDatum = o.datum("stundenDatum"),
        stundenVorlauf = o.optInt("stundenVorlauf", 20)
    )

    private fun fahrzeug(f: Fahrzeug) = JSONObject().apply {
        put("id", f.id); put("lagerort", f.lagerort); put("name", f.name)
        put("kennzeichen", f.kennzeichen); put("bemerkung", f.bemerkung)
        put("fristen", JSONArray().apply { f.fristen.forEach { put(frist(it)) } })
        put("betriebsstunden", f.betriebsstunden)
        f.stundenStand?.let { put("stundenStand", it) }
        setzeDatum("stundenDatum", f.stundenDatum)
        put("stundenVorlauf", f.stundenVorlauf)
    }

    private fun feuer(o: JSONObject) = Feuerloescher(
        id = o.text("id").ifEmpty { neueId() },
        lagerort = o.text("lagerort"),
        bezeichnung = o.text("bezeichnung"),
        standort = o.text("standort"),
        nummer = o.text("nummer"),
        letztePruefung = o.ym("letztePruefung"),
        bemerkung = o.text("bemerkung"),
        eingesteuertAm = o.datum("eingesteuertAm"),
        abgegebenAm = o.datum("abgegebenAm"),
        abgabeOrt = o.text("abgabeOrt")
    )

    private fun feuer(f: Feuerloescher) = JSONObject().apply {
        put("id", f.id); put("lagerort", f.lagerort); put("bezeichnung", f.bezeichnung)
        put("standort", f.standort); put("nummer", f.nummer)
        setzeYm("letztePruefung", f.letztePruefung); put("bemerkung", f.bemerkung)
        setzeDatum("eingesteuertAm", f.eingesteuertAm); setzeDatum("abgegebenAm", f.abgegebenAm)
        put("abgabeOrt", f.abgabeOrt)
    }
}

// ---------------------------------------------------------------------------------------------
// Termine (gemeinsame Sicht für Prüfplan, Erinnerungen, Kalender)
// ---------------------------------------------------------------------------------------------

sealed class Ziel {
    data class GeraetZiel(val g: Geraet) : Ziel()
    data class FeuerZiel(val f: Feuerloescher) : Ziel()
    data class FristZiel(val fahrzeugId: String, val frist: Frist) : Ziel()
    data class PruefungZiel(val p: Pruefung) : Ziel()
}

enum class Art(val bereich: String) { KALMAT("Kal-Mat"), FEUER("Feuerlöscher"), FRIST("Fahrzeug"), PRUEFUNG("Prüfung") }

data class Termin(
    val id: String,
    val art: Art,
    val titel: String,
    val detail: String,
    val lagerort: String,
    val monat: YM,
    val status: Status,
    val mitVorlauf: Boolean,
    val ziel: Ziel
)

fun Daten.termine(ort: String?): List<Termin> {
    val t = mutableListOf<Termin>()
    for (g in geraete) {
        if ((ort != null && g.lagerort != ort) || g.abgegebenAm != null) continue
        val n = g.naechstePruefung ?: continue
        val d = listOfNotNull(
            g.versorgNr.takeIf { it.isNotEmpty() }?.let { "MatNr $it" },
            g.serialNr.takeIf { it.isNotEmpty() }?.let { "SN $it" }
        ).joinToString(" · ")
        t += Termin("g-${g.id}", Art.KALMAT, g.titel, d, g.lagerort, n, g.status, true, Ziel.GeraetZiel(g))
    }
    for (f in feuerloescher) {
        if ((ort != null && f.lagerort != ort) || f.abgegebenAm != null) continue
        val n = f.naechstePruefung ?: continue
        val d = listOf(f.standort, if (f.nummer.isEmpty()) "" else "Nr ${f.nummer}").filter { it.isNotEmpty() }.joinToString(" · ")
        t += Termin("f-${f.id}", Art.FEUER, f.titel, d, f.lagerort, n, f.status, true, Ziel.FeuerZiel(f))
    }
    for (p in pruefungen) {
        if ((ort != null && p.lagerort != ort) || p.abgegebenAm != null) continue
        val n = p.naechstePruefung ?: continue
        t += Termin("p-${p.id}", Art.PRUEFUNG, p.titel, p.art, p.lagerort, n, p.status, p.intervall > 1, Ziel.PruefungZiel(p))
    }
    for (fz in fahrzeuge) {
        if (ort != null && fz.lagerort != ort) continue
        for (fr in fz.fristen) {
            if (!fr.aktiv || fr.abgegebenAm != null || fz.zaehltStunden(fr)) continue   // Stunden-Fristen haben kein Datum
            val n = fr.naechste ?: continue
            t += Termin("v-${fz.id}-${fr.id}", Art.FRIST, "${fristName(fr.id)} – ${fz.anzeigeName}", Frist.intervallText(fr.intervall),
                fz.lagerort, n, fr.status, fr.intervall > 1, Ziel.FristZiel(fz.id, fr))
        }
    }
    return t.sortedBy { it.monat.index }
}

fun Daten.anzahlFaellig(ort: String): Int =
    geraete.count { it.lagerort == ort && it.istFaellig } +
        feuerloescher.count { it.lagerort == ort && it.istFaellig } +
        pruefungen.count { it.lagerort == ort && it.istFaellig } +
        fahrzeuge.filter { it.lagerort == ort }.sumOf { it.faelligAnzahl }

/** „1.250 h“ */
fun stundenText(h: Double?): String {
    if (h == null) return "–"
    val f = java.text.NumberFormat.getNumberInstance(Locale.GERMANY).apply { maximumFractionDigits = 1 }
    return f.format(h) + " h"
}

/** „noch 80 h“ / „12 h drüber“ */
fun restText(rest: Double?): String = when {
    rest == null -> "Stand fehlt"
    rest <= 0 -> stundenText(-rest) + " drüber"
    else -> "noch " + stundenText(rest)
}

/** Eingabe „1.234,5“ / „1234.5“ → Zahl */
fun stundenLesen(text: String): Double? {
    var t = text.replace("h", "").trim()
    if (t.contains(',')) t = t.replace(".", "").replace(',', '.')
    else if (Regex("^\\d{1,3}(\\.\\d{3})+$").matches(t)) t = t.replace(".", "")
    return t.toDoubleOrNull()
}

/** alle Einträge, die ein Foto haben können */
val Daten.fotoIds: List<String> get() = geraete.map { it.id } + feuerloescher.map { it.id } + pruefungen.map { it.id } + fahrzeuge.map { it.id }
