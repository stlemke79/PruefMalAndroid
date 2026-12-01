package de.lemke.pruefmal

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------------------------------------
// Einheitliche Einträge
// ---------------------------------------------------------------------------------------------

enum class EintragArt { KALMAT, FEUER, FRIST, FAHRZEUG, PRUEFUNG }

data class Marke(val abgegeben: Boolean, val datum: Long)

data class Eintrag(
    val id: String,
    val art: EintragArt,
    val titel: String,
    val unter: String,
    val monat: YM?,
    val status: Status,
    val marke: Marke?,
    val geraet: Geraet? = null,
    val feuer: Feuerloescher? = null,
    val fahrzeug: Fahrzeug? = null,
    val frist: Frist? = null,
    val pruefung: Pruefung? = null,
    /** Betriebsstunden statt Monat */
    val stunden: String? = null,
    val rest: String? = null,
    val sortIndex: Int? = null
) {
    val sortierung: Int get() = sortIndex ?: monat?.index ?: Int.MAX_VALUE
}

fun fristName(id: String) = when (id) {
    "CO" -> "CO-Prüfung"
    "HEFT" -> "Heftprüfung"
    else -> id
}

/** Rückweg für den Import: „CO-Prüfung“ → CO, „Heftprüfung“ → HEFT, sonst Großbuchstaben */
fun fristId(name: String): String = when (val n = name.trim().uppercase()) {
    "CO-PRÜFUNG", "CO-PRUEFUNG" -> "CO"
    "HEFTPRÜFUNG", "HEFTPRUEFUNG", "HEFT-PRÜFUNG" -> "HEFT"
    else -> n
}

private fun marke(ab: Long?, ein: Long?): Marke? = ab?.let { Marke(true, it) } ?: ein?.let { Marke(false, it) }

fun eintragVon(g: Geraet, mitOrt: Boolean = true): Eintrag {
    val nr = listOf(g.versorgNr, if (g.serialNr.isEmpty()) "" else "SN ${g.serialNr}").filter { it.isNotEmpty() }.joinToString(" · ")
    return Eintrag("g-${g.id}", EintragArt.KALMAT, g.titel,
        listOf(nr, if (mitOrt) g.lagerort else "").filter { it.isNotEmpty() }.joinToString(" · "),
        g.naechstePruefung, g.status, marke(g.abgegebenAm, null), geraet = g)
}

fun eintragVon(f: Feuerloescher, mitOrt: Boolean = true): Eintrag =
    Eintrag("f-${f.id}", EintragArt.FEUER, f.titel,
        listOf(f.standort, if (f.nummer.isEmpty()) "" else "Nr ${f.nummer}", if (mitOrt) f.lagerort else "").filter { it.isNotEmpty() }.joinToString(" · "),
        f.naechstePruefung, f.status, marke(f.abgegebenAm, f.eingesteuertAm), feuer = f)

fun eintragVon(p: Pruefung, mitOrt: Boolean = true): Eintrag =
    Eintrag("p-${p.id}", EintragArt.PRUEFUNG, p.titel,
        listOf(p.art, if (mitOrt) p.lagerort else "").filter { it.isNotEmpty() }.joinToString(" · "),
        p.naechstePruefung, p.status, marke(p.abgegebenAm, p.eingesteuertAm), pruefung = p)

fun eintragVon(v: Fahrzeug, fr: Frist, imFahrzeug: Boolean): Eintrag =
    Eintrag("v-${v.id}-${fr.id}", EintragArt.FRIST,
        if (imFahrzeug) fristName(fr.id) else "${fristName(fr.id)} · ${v.name}",
        if (imFahrzeug) (if (v.zaehltStunden(fr)) fr.stundenIntervall?.let { "alle $it h" } ?: "nach Stunden – Intervall fehlt" else Frist.intervallText(fr.intervall))
        else listOf(v.kennzeichen, v.lagerort).filter { it.isNotEmpty() }.joinToString(" · "),
        fr.naechste, v.status(fr), marke(fr.abgegebenAm, fr.eingesteuertAm), fahrzeug = v, frist = fr,
        stunden = if (v.zaehltStunden(fr)) stundenZeile(v, fr) else null,
        rest = if (v.zaehltStunden(fr)) stundenRest(v, fr) else null,
        sortIndex = v.sortIndex(fr))

fun dringendste(v: Fahrzeug): Frist? = v.fristen.filter { it.aktiv && v.sortIndex(it) != Int.MAX_VALUE }.minByOrNull { v.sortIndex(it) }

fun eintragVon(v: Fahrzeug, mitOrt: Boolean = true): Eintrag {
    val w = dringendste(v)
    val aktive = v.fristen.filter { it.aktiv }
    val unter = listOf(if (mitOrt) v.lagerort else "", w?.let { "nächste: ${fristName(it.id)}" } ?: "keine Frist").filter { it.isNotEmpty() }.joinToString(" · ")
    return Eintrag("fz-${v.id}", EintragArt.FAHRZEUG, v.anzeigeName, unter, w?.naechste,
        w?.let { v.status(it) } ?: Status.KEIN_DATUM,
        marke(aktive.mapNotNull { it.abgegebenAm }.maxOrNull(), aktive.mapNotNull { it.eingesteuertAm }.maxOrNull()), fahrzeug = v,
        stunden = w?.takeIf { v.zaehltStunden(it) }?.let { stundenZeile(v, it) },
        rest = w?.takeIf { v.zaehltStunden(it) }?.let { stundenRest(v, it) },
        sortIndex = w?.let { v.sortIndex(it) })
}

/** Offene Termine (ohne Abgegebene), dringendste zuerst */
fun Daten.uebersicht(ort: String?): List<Eintrag> {
    val l = mutableListOf<Eintrag>()
    val mitOrt = ort == null
    geraete.filter { (ort == null || it.lagerort == ort) && it.abgegebenAm == null && it.naechstePruefung != null }.forEach { l += eintragVon(it, mitOrt) }
    feuerloescher.filter { (ort == null || it.lagerort == ort) && it.abgegebenAm == null && it.naechstePruefung != null }.forEach { l += eintragVon(it, mitOrt) }
    pruefungen.filter { (ort == null || it.lagerort == ort) && it.abgegebenAm == null && it.naechstePruefung != null }.forEach { l += eintragVon(it, mitOrt) }
    fahrzeuge.filter { ort == null || it.lagerort == ort }.forEach { v ->
        v.fristen.filter { it.aktiv && it.abgegebenAm == null && v.sortIndex(it) != Int.MAX_VALUE }.forEach { l += eintragVon(v, it, false) }
    }
    return l.sortedWith(compareBy({ it.sortierung }, { it.titel }))
}

enum class Bereich(val titel: String) { KALMAT("Kal-Mat"), FAHRZEUGE("Fahrzeuge"), FEUER("Feuerlöscher"), PRUEFUNGEN("Sonstige") }

enum class KalSortierung(val titel: String) { FAELLIGKEIT("Nach Fälligkeit"), MATNR("Nach MatNr"), SERIAL("Nach SerialNr."), EQUIP("Nach Equipment-Nr") }

fun Daten.bestand(b: Bereich, ort: String, suche: String, sort: KalSortierung = KalSortierung.FAELLIGKEIT): List<Eintrag> {
    val mitOrt = ort.isEmpty()
    val q = suche.trim().lowercase()
    fun passt(t: List<String>) = q.isEmpty() || t.joinToString(" ").lowercase().contains(q)
    val nachMonat = compareBy<Eintrag>({ it.sortierung }, { it.titel })
    return when (b) {
        Bereich.KALMAT -> {
            val l = geraete.filter { (ort.isEmpty() || it.lagerort == ort) && passt(listOf(it.materialtext, it.versorgNr, it.serialNr, it.equipmentNr, it.bemerkung)) }
            val s = when (sort) {
                KalSortierung.FAELLIGKEIT -> l.sortedBy { it.naechstePruefung?.index ?: Int.MAX_VALUE }
                KalSortierung.MATNR -> l.sortedBy { it.versorgNr.lowercase() }
                KalSortierung.SERIAL -> l.sortedBy { it.serialNr.lowercase() }
                KalSortierung.EQUIP -> l.sortedBy { it.equipmentNr.lowercase() }
            }
            s.map { eintragVon(it, mitOrt) }
        }
        Bereich.FEUER -> feuerloescher.filter { (ort.isEmpty() || it.lagerort == ort) && passt(listOf(it.bezeichnung, it.standort, it.nummer, it.bemerkung)) }
            .map { eintragVon(it, mitOrt) }.sortedWith(nachMonat)
        Bereich.PRUEFUNGEN -> pruefungen.filter { (ort.isEmpty() || it.lagerort == ort) && passt(listOf(it.bezeichnung, it.art, it.bemerkung)) }
            .map { eintragVon(it, mitOrt) }.sortedWith(nachMonat)
        Bereich.FAHRZEUGE -> fahrzeuge.filter { (ort.isEmpty() || it.lagerort == ort) && passt(listOf(it.name, it.kennzeichen, it.bemerkung)) }
            .map { eintragVon(it, mitOrt) }.sortedWith(nachMonat)
    }
}

/** obere Zeile rechts: „bei 1.250 h“ – oder was noch fehlt */
fun stundenZeile(v: Fahrzeug, fr: Frist): String =
    fr.naechsteStunden?.let { "bei ${stundenText(it)}" } ?: fr.stundenIntervall?.let { "alle $it h" } ?: "Intervall fehlt"

/** untere Zeile rechts: „noch 80 h“ / „12 h drüber“ – oder was einzutragen ist */
fun stundenRest(v: Fahrzeug, fr: Frist): String = when {
    fr.naechsteStunden == null -> "letzte Prüfung eintragen"
    v.stundenStand == null -> "Zählerstand fehlt"
    else -> restText(v.restStunden(fr))
}

/** Bereichs-Symbol eines Eintrags (überall dasselbe) */
val EintragArt.symbol: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        EintragArt.KALMAT -> Symbole.kalmat
        EintragArt.FEUER -> Symbole.feuer
        EintragArt.FRIST, EintragArt.FAHRZEUG -> Symbole.fahrzeug
        EintragArt.PRUEFUNG -> Symbole.pruefung
    }

val Bereich.symbol: androidx.compose.ui.graphics.vector.ImageVector
    get() = when (this) {
        Bereich.KALMAT -> Symbole.kalmat
        Bereich.FAHRZEUGE -> Symbole.fahrzeug
        Bereich.FEUER -> Symbole.feuer
        Bereich.PRUEFUNGEN -> Symbole.pruefung
    }

/** Aktueller Zeitpunkt als Monatsindex mit Bruchteil (z. B. Mitte des Monats = index + 0,5) */
private fun jetztMonate(): Double {
    val d = java.time.LocalDate.now()
    return YM(d.year, d.monthValue).index + (d.dayOfMonth - 1).toDouble() / d.lengthOfMonth()
}

/** Verbrauchter Anteil einer Frist nach Stunden (0..1), null wenn nicht berechenbar */
fun stundenAnteil(v: Fahrzeug, fr: Frist): Float? {
    val n = fr.naechsteStunden ?: return null
    val l = fr.letzteStunden ?: fr.stundenIntervall?.let { n - it } ?: return null
    val s = v.stundenStand ?: return null
    if (n <= l) return null
    if (s >= n) return 1f
    return ((s - l) / (n - l)).toFloat().coerceIn(0f, 1f)
}

/** Verbrauchter Anteil nach Monaten (0..1), null wenn nicht berechenbar; überfällig = voll */
fun monatsAnteil(letzte: YM?, naechste: YM?, intervall: Int?): Float? {
    val n = naechste ?: return null
    val l = letzte ?: intervall?.takeIf { it > 0 }?.let { n.adding(-it) } ?: return null
    val gesamt = n.index - l.index
    if (gesamt <= 0) return null
    if (n.index < YM.now().index) return 1f
    return ((jetztMonate() - l.index) / gesamt).toFloat().coerceIn(0f, 1f)
}

/** Anteil der abgelaufenen Gültigkeit (0..1) – null, wenn nicht berechenbar */
fun Eintrag.anteil(): Float? {
    val v = fahrzeug
    val fr = frist ?: v?.let { dringendste(it) }
    return when (art) {
        EintragArt.KALMAT -> geraet?.let { monatsAnteil(it.letztePruefung, it.naechstePruefung, null) }
        EintragArt.FEUER -> feuer?.let { monatsAnteil(it.letztePruefung, it.naechstePruefung, Feuerloescher.INTERVALL) }
        EintragArt.PRUEFUNG -> pruefung?.let { monatsAnteil(it.letztePruefung, it.naechstePruefung, it.intervall) }
        EintragArt.FRIST, EintragArt.FAHRZEUG -> {
            if (v == null || fr == null) null
            else if (v.zaehltStunden(fr)) stundenAnteil(v, fr)
            else monatsAnteil(fr.letzte, fr.naechste, fr.intervall)
        }
    }
}

/** Zeit-Gruppen für Übersicht und Bestand */
enum class ZeitGruppe(val titel: String) {
    UEBERFAELLIG("Überfällig"), DIESEN_MONAT("Diesen Monat"), DREI_MONATE("Nächste 3 Monate"), SPAETER("Später"), OHNE("Ohne Datum")
}

fun Eintrag.zeitGruppe(): ZeitGruppe {
    if (status == Status.UEBERFAELLIG) return ZeitGruppe.UEBERFAELLIG
    val s = sortierung
    if (s == Int.MAX_VALUE) return ZeitGruppe.OHNE
    val d = s - YM.now().index
    return when {
        d < 0 -> ZeitGruppe.UEBERFAELLIG
        d == 0 -> ZeitGruppe.DIESEN_MONAT
        d <= 3 -> ZeitGruppe.DREI_MONATE
        else -> ZeitGruppe.SPAETER
    }
}

/** Liste in Zeit-Gruppen aufteilen (Reihenfolge innerhalb bleibt erhalten, leere Gruppen fallen weg) */
fun List<Eintrag>.nachZeit(): List<Pair<ZeitGruppe, List<Eintrag>>> {
    val g = groupBy { it.zeitGruppe() }
    return ZeitGruppe.entries.mapNotNull { z -> g[z]?.takeIf { it.isNotEmpty() }?.let { z to it } }
}

/** Plaketten-Text einer Frist: „F3 −9“ (Monate bis fällig) bzw. „BS 80 h“ (Reststunden) */
fun plaketteText(v: Fahrzeug, fr: Frist): String {
    fun zahl(x: String, negativ: Boolean) = if (negativ) "−$x" else x
    if (v.zaehltStunden(fr)) {
        val r = v.restStunden(fr) ?: return "${fr.id} –"
        return "${fr.id} ${zahl(stundenText(kotlin.math.abs(r)), r < 0)}"
    }
    val n = fr.naechste ?: return "${fr.id} –"
    val d = n.index - YM.now().index
    return "${fr.id} ${zahl("${kotlin.math.abs(d)}", d < 0)}"
}

fun monatText(m: YM?): String =m?.let { "%02d/%04d".format(it.month, it.year) } ?: "–"

fun relativText(m: YM?): String {
    if (m == null) return "kein Datum"
    val d = m.index - YM.now().index
    return when {
        d < -1 -> "seit ${-d} Mon."
        d == -1 -> "seit 1 Mon."
        d == 0 -> "diesen Monat"
        else -> "in $d Mon."
    }
}

// ---------------------------------------------------------------------------------------------
// Aktionen (Wischen, Lang-Drücken, Knöpfe) – Dialoge hängen einmal an der Wurzel
// ---------------------------------------------------------------------------------------------

class Aktionen(private val store: Store) {
    var geraetEdit by mutableStateOf<Pair<Geraet, Boolean>?>(null)
    var feuerEdit by mutableStateOf<Pair<Feuerloescher, Boolean>?>(null)
    var pruefungEdit by mutableStateOf<Pair<Pruefung, Boolean>?>(null)
    var pruefungAbgabe by mutableStateOf<Pruefung?>(null)
    var loeschenPruefung by mutableStateOf<Pruefung?>(null)
    var fahrzeugEdit by mutableStateOf<Fahrzeug?>(null)
    var fristEdit by mutableStateOf<Pair<Fahrzeug, Frist>?>(null)
    /** Abgabe-Bogen; Frist = null → vom Fahrzeug aus (Vorauswahl: eingesteuerte Fristen) */
    var fristAbgabe by mutableStateOf<Pair<Fahrzeug, Frist?>?>(null)
    var fristenBogen by mutableStateOf<FristenBogenZiel?>(null)
    var kalAbgabe by mutableStateOf<Geraet?>(null)
    var feuerAbgabe by mutableStateOf<Feuerloescher?>(null)
    var neuesFahrzeugOrt by mutableStateOf<String?>(null)
    var neuerOrt by mutableStateOf(false)
    var loeschenGeraet by mutableStateOf<Geraet?>(null)
    var loeschenFeuer by mutableStateOf<Feuerloescher?>(null)
    var loeschenFahrzeug by mutableStateOf<Fahrzeug?>(null)
    var fotoGross by mutableStateOf<Bitmap?>(null)
    var toast by mutableStateOf<String?>(null)
    var stundenFahrzeug by mutableStateOf<Fahrzeug?>(null)
    /** Tablet-Standorte: „fahrzeugId|zeit“ für die große Karte */
    var kartenFokus by mutableStateOf<String?>(null)
    /** geöffnetes Fahrzeug (Detailseite) */
    var fahrzeugOffen by mutableStateOf<String?>(null)

    private val haupt = Handler(Looper.getMainLooper())
    private var toastNr = 0

    fun meldung(text: String) {
        val nr = ++toastNr
        toast = text
        haupt.postDelayed({ if (nr == toastNr) toast = null }, 1800)
    }

    private fun spaeter(f: () -> Unit) { haupt.postDelayed(f, 350) }

    private fun ortOder(ort: String) = ort.ifEmpty { store.daten.lagerorte.firstOrNull() ?: "" }

    fun neuesGeraet(ort: String) { geraetEdit = Geraet(lagerort = ortOder(ort)) to true }
    fun neuerFeuerloescher(ort: String) { feuerEdit = Feuerloescher(lagerort = ortOder(ort)) to true }
    fun fahrzeugAnlegen(ort: String) { neuesFahrzeugOrt = ortOder(ort) }
    fun neuePruefung(ort: String) { pruefungEdit = Pruefung(lagerort = ortOder(ort)) to true }

    fun label1(e: Eintrag) = when (e.art) {
        EintragArt.KALMAT -> if (e.geraet?.abgegebenAm != null) "Zurück" else "Abgegeben"
        EintragArt.FEUER, EintragArt.PRUEFUNG -> "Geprüft"
        else -> "Eingesteuert"
    }

    fun label2(e: Eintrag) = when (e.art) {
        EintragArt.KALMAT, EintragArt.FEUER, EintragArt.PRUEFUNG -> "Prüfdatum"
        else -> if (hatAbgabe(e)) "Erledigt" else "Abgegeben"
    }

    /** Fahrzeug/Frist ist (teilweise) abgegeben → zweite Aktion = „Erledigt“ */
    fun hatAbgabe(e: Eintrag) = when (e.art) {
        EintragArt.FRIST -> e.frist?.abgegebenAm != null
        EintragArt.FAHRZEUG -> e.fahrzeug?.fristen?.any { it.aktiv && it.abgegebenAm != null } == true
        else -> false
    }

    /** Antippen: Kal-Mat/Feuerlöscher → Editor, Frist/Fahrzeug → Fahrzeugseite */
    fun oeffnen(e: Eintrag) {
        when (e.art) {
            EintragArt.KALMAT -> e.geraet?.let { geraetEdit = it to false }
            EintragArt.FEUER -> e.feuer?.let { feuerEdit = it to false }
            EintragArt.PRUEFUNG -> e.pruefung?.let { pruefungEdit = it to false }
            else -> e.fahrzeug?.let { fahrzeugOffen = it.id }
        }
    }

    fun aktion1(e: Eintrag) {
        when (e.art) {
            EintragArt.KALMAT -> e.geraet?.let { g -> if (g.abgegebenAm != null) zurueck(g) else kalAbgabe = g }
            EintragArt.FEUER -> e.feuer?.let { geprueft(it) }
            EintragArt.PRUEFUNG -> e.pruefung?.let { pruefungGeprueft(it) }
            EintragArt.FRIST -> { val v = e.fahrzeug; val fr = e.frist; if (v != null && fr != null) einsteuern(v, fr) }
            EintragArt.FAHRZEUG -> e.fahrzeug?.let { v -> fristenBogen = FristenBogenZiel(v, BogenModus.EINSTEUERN) }
        }
    }

    fun aktion2(e: Eintrag) {
        when (e.art) {
            EintragArt.KALMAT -> e.geraet?.let { geraetEdit = it to false }
            EintragArt.FEUER -> e.feuer?.let { feuerEdit = it to false }
            EintragArt.PRUEFUNG -> e.pruefung?.let { pruefungEdit = it to false }
            EintragArt.FRIST -> { val v = e.fahrzeug; val fr = e.frist; if (v != null && fr != null) abgeben(v, fr) }
            EintragArt.FAHRZEUG -> e.fahrzeug?.let { v ->
                if (hatAbgabe(e)) { fristenBogen = FristenBogenZiel(v, BogenModus.ERLEDIGT) } else { fristAbgabe = v to null }
            }
        }
    }

    fun standSichern(v: Fahrzeug, h: Double) {
        store.stundenSetzen(v.id, h)
        val neu = store.daten.fahrzeuge.firstOrNull { it.id == v.id } ?: v
        val faellig = neu.fristen.filter { neu.zaehltStunden(it) && neu.istFaellig(it) }.map { fristName(it.id) }
        meldung("Stand ${stundenText(h)}" + if (faellig.isEmpty()) "" else " – fällig: " + faellig.joinToString(", "))
    }

    fun zurueck(g: Geraet) {
        val n = g.copy(abgegebenAm = null, abgabeOrt = "")
        store.speichern(n)
        meldung("Zurück: ${g.titel} – Prüfdatum eintragen")
        spaeter { geraetEdit = n to false }
    }

    fun kalAbgeben(g: Geraet, ort: String) {
        store.speichern(g.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = ort))
        meldung("Abgegeben: ${g.titel}")
    }

    private fun feuerAendern(alt: Feuerloescher, neu: Feuerloescher) {
        store.feuerSpeichern(neu)
        if ((alt.eingesteuertAm != null || alt.abgegebenAm != null) && neu.eingesteuertAm == null && neu.abgegebenAm == null) {
            spaeter { feuerEdit = neu to false }
        }
    }

    fun geprueft(f: Feuerloescher) {
        val n = f.copy(letztePruefung = YM.now(), eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
        store.feuerSpeichern(n)
        meldung("Geprüft: ${f.titel} – nächste ${n.naechstePruefung?.short ?: "–"}")
    }

    fun feuerEinsteuern(f: Feuerloescher) {
        val an = f.eingesteuertAm == null
        feuerAendern(f, f.copy(eingesteuertAm = if (an) System.currentTimeMillis() else null))
        meldung((if (an) "Eingesteuert: " else "Einsteuerung aufgehoben: ") + f.titel)
    }

    fun feuerAbgeben(f: Feuerloescher) {
        if (f.abgegebenAm != null) {
            feuerAendern(f, f.copy(abgegebenAm = null, abgabeOrt = ""))
            meldung("Abgabe aufgehoben: ${f.titel}")
        } else feuerAbgabe = f
    }

    fun feuerAbgabeSichern(f: Feuerloescher, ort: String) {
        feuerAendern(f, f.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = ort))
        meldung("Abgegeben: ${f.titel}")
    }

    private fun pruefungAendern(alt: Pruefung, neu: Pruefung) {
        store.pruefungSpeichern(neu)
        if ((alt.eingesteuertAm != null || alt.abgegebenAm != null) && neu.eingesteuertAm == null && neu.abgegebenAm == null) {
            spaeter { pruefungEdit = neu to false }
        }
    }

    fun pruefungGeprueft(p: Pruefung) {
        val n = p.copy(letztePruefung = YM.now(), naechstePruefung = YM.now().adding(p.intervall),
            eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
        store.pruefungSpeichern(n)
        meldung("Geprüft: ${p.titel} – nächste ${n.naechstePruefung?.short ?: "–"}")
    }

    fun pruefungEinsteuern(p: Pruefung) {
        val an = p.eingesteuertAm == null
        pruefungAendern(p, p.copy(eingesteuertAm = if (an) System.currentTimeMillis() else null))
        meldung((if (an) "Eingesteuert: " else "Einsteuerung aufgehoben: ") + p.titel)
    }

    fun pruefungAbgeben(p: Pruefung) {
        if (p.abgegebenAm != null) {
            pruefungAendern(p, p.copy(abgegebenAm = null, abgabeOrt = ""))
            meldung("Abgabe aufgehoben: ${p.titel}")
        } else pruefungAbgabe = p
    }

    fun pruefungAbgabeSichern(p: Pruefung, ort: String) {
        pruefungAendern(p, p.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = ort))
        meldung("Abgegeben: ${p.titel}")
    }

    private fun fristAendern(v: Fahrzeug, alt: Frist, neu: Frist) {
        store.fristSpeichern(v.id, neu)
        if ((alt.eingesteuertAm != null || alt.abgegebenAm != null) && neu.eingesteuertAm == null && neu.abgegebenAm == null) {
            spaeter { fristEdit = v to neu }
        }
    }

    fun einsteuern(v: Fahrzeug, fr: Frist) {
        val an = fr.eingesteuertAm == null
        fristAendern(v, fr, fr.copy(eingesteuertAm = if (an) System.currentTimeMillis() else null))
        meldung((if (an) "Eingesteuert: " else "Einsteuerung aufgehoben: ") + "${fristName(fr.id)} · ${v.name}")
    }

    fun abgeben(v: Fahrzeug, fr: Frist) {
        // zurück → gleich als erledigt eintragen (Bogen mit dieser Frist vorausgewählt)
        if (fr.abgegebenAm != null) fristenBogen = FristenBogenZiel(v, BogenModus.ERLEDIGT, fr.id)
        else fristAbgabe = v to fr
    }
}

val LokaleAktionen = staticCompositionLocalOf<Aktionen> { error("Aktionen fehlen") }

// ---------------------------------------------------------------------------------------------
// Bausteine
// ---------------------------------------------------------------------------------------------

@Composable
fun punktFarbe(s: Status): Color = statusFarbe(s)

@Composable
fun MarkenChip(m: Marke) {
    val f = if (m.abgegeben) P.farben.stahlblau else P.farben.akzent
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(16.dp).clip(CircleShape).background(f), contentAlignment = Alignment.Center) {
            Icon(if (m.abgegeben) Icons.Filled.Inventory2 else Icons.Filled.CalendarMonth, null,
                tint = P.farben.aufAkzent.takeIf { !m.abgegeben } ?: Color.White, modifier = Modifier.size(10.dp))
        }
        Text(" " + Formate.text(Formate.tagMonat, m.datum),
            fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp)
    }
}

/** Dünner Balken: verbrauchter Anteil der Gültigkeit */
@Composable
fun FortschrittsBalken(anteil: Float, farbe: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(P.farben.rand)) {
        Box(Modifier.fillMaxWidth(anteil.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(farbe))
    }
}

/** Bereichs-Symbol auf statusgetöntem Grund */
@Composable
fun SymbolKachel(icon: androidx.compose.ui.graphics.vector.ImageVector, status: Status, beschreibung: String? = null) {
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(plaketteFarbe(status)), contentAlignment = Alignment.Center) {
        Icon(icon, beschreibung, tint = statusFarbe(status), modifier = Modifier.size(18.dp))
    }
}

/** Kleine Pille „F3 −9“ in Statusfarbe */
@Composable
fun Plakette(text: String, status: Status, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(plaketteFarbe(status))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = plaketteVorlesen(text) }
            .heightIn(min = if (onClick != null) 32.dp else 0.dp)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, color = statusFarbe(status), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
fun EintragInhalt(e: Eintrag, pfeil: Boolean = false) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val fotoId = e.geraet?.id ?: e.feuer?.id ?: e.pruefung?.id ?: e.fahrzeug?.id
    // Vorschau im Hintergrund dekodieren (nicht im Hauptthread beim Scrollen); aus dem Cache sofort
    val vorschau = produceState(fotoId?.let { Fotos.ausCache(it) }, fotoId, store.fotoVersion) {
        value = fotoId?.let { id -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Fotos.vorschau(ctx, id) } }
    }.value
    val anteil = e.anteil()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .semantics(mergeDescendants = true) {
                if (anteil != null) stateDescription = "${(anteil * 100).toInt()} Prozent der Gültigkeit verstrichen"
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // immer die Plakette vorn (Monat auf einen Blick); ein Foto sitzt klein unten rechts
        Box {
            MiniPlakette(e.monat, punktFarbe(e.status))
            if (vorschau != null) androidx.compose.foundation.Image(
                vorschau.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp).size(20.dp)
                    .clip(CircleShape).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.titel, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                e.marke?.let { MarkenChip(it); Text("  ·  ", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(e.unter, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            anteil?.let { FortschrittsBalken(it, statusFarbe(e.status), Modifier.padding(top = 6.dp)) }
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(e.stunden ?: monatText(e.monat), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (e.status == Status.ABGEGEBEN) "abgegeben" else (e.rest ?: relativText(e.monat)), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                color = if (e.status == Status.OK || e.status == Status.KEIN_DATUM) MaterialTheme.colorScheme.onSurfaceVariant else punktFarbe(e.status))
        }
        if (pfeil) Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
    }
}

/** Zeile mit Wischen (rechts = Aktion 1, links = Aktion 2), Antippen und Lang-Drücken-Menü */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun EintragZeile(e: Eintrag, pfeil: Boolean = false, onTap: (() -> Unit)? = null) {
    val a = LokaleAktionen.current
    var menue by remember { mutableStateOf(false) }
    val zustand = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> a.aktion1(e)
            SwipeToDismissBoxValue.EndToStart -> a.aktion2(e)
            else -> {}
        }
        false
    })
    Box {
        SwipeToDismissBox(
            zustand,
            backgroundContent = {
                val rechts = zustand.dismissDirection == SwipeToDismissBoxValue.EndToStart
                Box(
                    Modifier.fillMaxSize().background(if (rechts) P.farben.stahlblau else P.farben.akzent).padding(horizontal = 20.dp),
                    contentAlignment = if (rechts) Alignment.CenterEnd else Alignment.CenterStart
                ) {
                    Text(if (rechts) a.label2(e) else a.label1(e), color = if (rechts) Color.White else P.farben.aufAkzent, fontWeight = FontWeight.SemiBold)
                }
            }
        ) {
            Box(Modifier.background(MaterialTheme.colorScheme.surface).combinedClickable(
                onClick = { onTap?.invoke() ?: a.oeffnen(e) },
                onLongClick = { menue = true }
            )) { EintragInhalt(e, pfeil) }
        }
        DropdownMenu(menue, { menue = false }) {
            EintragMenue(e) { menue = false }
        }
    }
}

@Composable
private fun EintragMenue(e: Eintrag, zu: () -> Unit) {
    val a = LokaleAktionen.current
    @Composable fun punkt(t: String, rot: Boolean = false, f: () -> Unit) =
        DropdownMenuItem(text = { Text(t, color = if (rot) P.farben.ziegelrot else Color.Unspecified) }, onClick = { zu(); f() })
    when (e.art) {
        EintragArt.KALMAT -> e.geraet?.let { g ->
            punkt(if (g.abgegebenAm != null) "Zurück erhalten" else "Abgegeben …") { a.aktion1(e) }
            punkt("Prüfdatum ändern") { a.geraetEdit = g to false }
            punkt("Foto hinzufügen") { a.geraetEdit = g to false }
            punkt("Löschen", true) { a.loeschenGeraet = g }
        }
        EintragArt.FEUER -> e.feuer?.let { f ->
            punkt("Als geprüft markieren") { a.geprueft(f) }
            punkt(if (f.eingesteuertAm != null) "Einsteuerung aufheben" else "Eingesteuert") { a.feuerEinsteuern(f) }
            punkt(if (f.abgegebenAm != null) "Abgabe aufheben" else "Abgegeben …") { a.feuerAbgeben(f) }
            punkt("Prüfdatum ändern") { a.feuerEdit = f to false }
            punkt("Löschen", true) { a.loeschenFeuer = f }
        }
        EintragArt.PRUEFUNG -> e.pruefung?.let { p ->
            punkt("Als geprüft markieren") { a.pruefungGeprueft(p) }
            punkt(if (p.eingesteuertAm != null) "Einsteuerung aufheben" else "Eingesteuert") { a.pruefungEinsteuern(p) }
            punkt(if (p.abgegebenAm != null) "Abgabe aufheben" else "Abgegeben …") { a.pruefungAbgeben(p) }
            punkt("Prüfdatum ändern") { a.pruefungEdit = p to false }
            punkt("Löschen", true) { a.loeschenPruefung = p }
        }
        EintragArt.FRIST -> {
            val v = e.fahrzeug; val fr = e.frist
            if (v != null && fr != null) {
                punkt(if (fr.eingesteuertAm != null) "Einsteuerung aufheben" else "Eingesteuert") { a.einsteuern(v, fr) }
                punkt(if (fr.abgegebenAm != null) "Erledigt …" else "Abgegeben …") { a.abgeben(v, fr) }
                punkt("Prüfdatum ändern") { a.fristEdit = v to fr }
                punkt("Fahrzeug öffnen") { a.fahrzeugOffen = v.id }
            }
        }
        EintragArt.FAHRZEUG -> e.fahrzeug?.let { v ->
            punkt("Eingesteuert …") { a.fristenBogen = FristenBogenZiel(v, BogenModus.EINSTEUERN) }
            punkt("Abgegeben …") { a.fristAbgabe = v to null }
            punkt("Erledigt …") { a.fristenBogen = FristenBogenZiel(v, BogenModus.ERLEDIGT) }
            punkt("Fristen öffnen") { a.fahrzeugOffen = v.id }
            punkt("Fahrzeug bearbeiten") { a.fahrzeugEdit = v }
            punkt("Löschen", true) { a.loeschenFahrzeug = v }
        }
    }
}

/** Weiße Karte mit Trennlinien für eine Gruppe von Zeilen */
fun LazyListScope.kartenGruppe(liste: List<Eintrag>, pfeil: (Eintrag) -> Boolean = { false }, onTap: ((Eintrag) -> Unit)? = null) {
    items(liste.size, key = { liste[it].id }) { i ->
        val e = liste[i]
        val form = when {
            liste.size == 1 -> RoundedCornerShape(14.dp)
            i == 0 -> RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
            i == liste.size - 1 -> RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)
            else -> RoundedCornerShape(0.dp)
        }
        Column(Modifier.clip(form).background(MaterialTheme.colorScheme.surface)) {
            if (i > 0) HorizontalDivider(color = P.farben.rand, modifier = Modifier.padding(start = 58.dp))
            EintragZeile(e, pfeil(e), onTap?.let { f -> { f(e) } })
        }
    }
}

/** Liste nach Zeit gruppiert: je Gruppe Titel + Karte */
fun LazyListScope.zeitGruppen(liste: List<Eintrag>, pfeil: (Eintrag) -> Boolean = { false }, onTap: ((Eintrag) -> Unit)? = null) {
    liste.nachZeit().forEach { (z, l) ->
        item(key = "zeit-${z.name}") { GruppenTitel(z.titel, "${l.size}") }
        kartenGruppe(l, pfeil, onTap)
        item(key = "zeit-${z.name}-abstand") { Spacer(Modifier.height(6.dp)) }
    }
}

/** Großer Titel mit Lagerort-Auswahl als Menü: „ELKO ▾“ */
@Composable
fun OrtTitel(ort: String, orte: List<String>, unter: String, onOrt: (String) -> Unit, aktion: (@Composable () -> Unit)? = null) {
    var offen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Box {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { offen = true }, verticalAlignment = Alignment.CenterVertically) {
                    Text(ort.ifEmpty { "Alle" }, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Icon(Icons.Filled.KeyboardArrowDown, "Lagerort wählen", tint = P.farben.akzent, modifier = Modifier.size(30.dp))
                }
                DropdownMenu(offen, { offen = false }) {
                    (listOf("" to "Alle Lagerorte") + orte.map { it to it }).forEach { (wert, text) ->
                        DropdownMenuItem(text = { Text(text) }, leadingIcon = { if (wert == ort) Icon(Icons.Filled.Check, null) },
                            onClick = { offen = false; onOrt(wert) })
                    }
                }
            }
            if (unter.isNotEmpty()) Text(unter, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        aktion?.invoke()
    }
}

@Composable
fun LagerChips(gewaehlt: String, orte: List<String>, onWahl: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf("" to "Alle") + orte.map { it to it }).forEach { (wert, text) ->
            val an = wert == gewaehlt
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(if (an) P.farben.akzent else P.farben.fuellung)
                    .clickable { onWahl(wert) }.heightIn(min = 36.dp).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (an) P.farben.aufAkzent else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Kopf der Übersicht: Jahres-Plakette, daneben überfällig / bald fällig / in Ordnung (antippen = filtern) */
@Composable
fun Zaehler(ueber: Int, bald: Int, ok: Int, filter: Status?, monate: Monatszustaende = emptyMap(), onFilter: (Status?) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        PlaketteAnsicht(YM.now().year, monate, Modifier.size(150.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(Triple(ueber, "überfällig", Status.UEBERFAELLIG), Triple(bald, "bald fällig", Status.FAELLIG), Triple(ok, "in Ordnung", Status.OK))
                .forEach { (n, t, s) ->
                    val an = filter == s
                    val f = punktFarbe(s)
                    val alpha by androidx.compose.animation.core.animateFloatAsState(if (filter == null || an) 1f else 0.5f, label = "zaehler")
                    Column(
                        Modifier.graphicsLayer { this.alpha = alpha }.clip(RoundedCornerShape(10.dp))
                            .selectable(an, onClick = { onFilter(if (an) null else s) }, role = androidx.compose.ui.semantics.Role.Tab)
                            .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text("$n", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = f, maxLines = 1, lineHeight = 32.sp)
                        Text(t, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Box(Modifier.padding(top = 3.dp).size(22.dp, 3.dp).clip(RoundedCornerShape(50)).background(if (an) f else Color.Transparent))
                    }
                }
        }
    }
}

@Composable
fun GruppenTitel(links: String, rechts: String = "") {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 6.dp)) {
        Text(links.uppercase(), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (rechts.isNotEmpty()) Text(rechts, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Hinweis(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}

@Composable
fun GrosserTitel(text: String, unter: String = "", aktion: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(text, fontSize = 32.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (unter.isNotEmpty()) Text(unter, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        aktion?.invoke()
    }
}

@Composable
fun RundKnopf(icon: androidx.compose.ui.graphics.vector.ImageVector, beschreibung: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(P.farben.fuellung).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Icon(icon, beschreibung, tint = P.farben.akzent) }
}

@Composable
fun PlusMenue(ort: String, fab: Boolean = false) {
    val a = LokaleAktionen.current
    var offen by remember { mutableStateOf(false) }
    Box {
        // Android: Anlegen über den runden Knopf unten rechts (Floating Action Button)
        if (fab) FloatingActionButton(onClick = { offen = true }, containerColor = P.farben.akzent, contentColor = P.farben.aufAkzent) {
            Icon(Icons.Filled.Add, "Eintrag hinzufügen")
        } else RundKnopf(Icons.Filled.Add, "Eintrag hinzufügen") { offen = true }
        DropdownMenu(offen, { offen = false }) {
            DropdownMenuItem(text = { Text("Kal-Mat") }, onClick = { offen = false; a.neuesGeraet(ort) })
            DropdownMenuItem(text = { Text("Fahrzeug") }, onClick = { offen = false; a.fahrzeugAnlegen(ort) })
            DropdownMenuItem(text = { Text("Feuerlöscher") }, onClick = { offen = false; a.neuerFeuerloescher(ort) })
            DropdownMenuItem(text = { Text("Sonstige Prüfung") }, onClick = { offen = false; a.neuePruefung(ort) })
        }
    }
}

@Composable
fun ToastAnzeige(text: String?, modifier: Modifier = Modifier) {
    AnimatedVisibility(text != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(text ?: "", color = MaterialTheme.colorScheme.background, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.onSurface).padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

// ---------------------------------------------------------------------------------------------
// Übersicht
// ---------------------------------------------------------------------------------------------

@Composable
fun UebersichtSeite(ort: String, onOrt: (String) -> Unit, fabUnten: androidx.compose.ui.unit.Dp = 16.dp) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var filter by remember { mutableStateOf<Status?>(null) }
    val daten = store.daten
    // Übersicht zeigt immer alle Lagerorte (Lagerort-Filter gibt es im Bestand)
    val alle = remember(daten) { daten.uebersicht(null) }
    val monate = remember(alle) { plakettenMonate(alle) }
    val liste = filter?.let { f -> alle.filter { it.status == f } } ?: alle.filter { it.status == Status.UEBERFAELLIG || it.status == Status.FAELLIG }
    val titel = when (filter) {
        Status.UEBERFAELLIG -> "Überfällig"
        Status.FAELLIG -> "Fällig"
        Status.OK -> "In Ordnung"
        else -> "Überfällig und bald fällig"
    }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp)) {
        item { GrosserTitel("Übersicht") }
        item {
            Box(Modifier.padding(vertical = 8.dp)) {
                Zaehler(alle.count { it.status == Status.UEBERFAELLIG }, alle.count { it.status == Status.FAELLIG }, alle.count { it.status == Status.OK }, filter, monate) { filter = it }
            }
        }
        if (liste.isEmpty()) {
            item { GruppenTitel(titel, "0 Einträge") }
            item {
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(if (filter == null) "Nichts überfällig oder fällig" else "Keine Einträge", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        zeitGruppen(liste)
        item { Hinweis("Nach rechts wischen: ${"Abgegeben / Geprüft / Eingesteuert"} · nach links: Prüfdatum / Abgegeben · lange drücken für mehr") }
    }
    Box(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = fabUnten)) { PlusMenue(ort, fab = true) }
    }
}

// ---------------------------------------------------------------------------------------------
// Bestand
// ---------------------------------------------------------------------------------------------

@Composable
fun BestandSeite(ort: String, onOrt: (String) -> Unit, festerBereich: Bereich? = null) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val ui = remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    var bereichWahl by remember { mutableStateOf(Bereich.entries.getOrElse(ui.getInt("bestandBereich", 0)) { Bereich.KALMAT }) }
    val bereich = festerBereich ?: bereichWahl
    var sort by remember { mutableStateOf(KalSortierung.entries.getOrElse(ui.getInt("kalSortierung", 0)) { KalSortierung.FAELLIGKEIT }) }
    var suche by remember { mutableStateOf("") }
    var sortMenue by remember { mutableStateOf(false) }
    val daten = store.daten
    val liste = remember(daten, bereich, ort, suche, sort) { daten.bestand(bereich, ort, suche, sort) }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp)) {
        item {
            OrtTitel(ort, store.daten.lagerorte, festerBereich?.titel ?: "Bestand", onOrt) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (bereich == Bereich.KALMAT) Box {
                        RundKnopf(Icons.Filled.SwapVert, "Sortieren") { sortMenue = true }
                        DropdownMenu(sortMenue, { sortMenue = false }) {
                            KalSortierung.entries.forEach { s ->
                                DropdownMenuItem(text = { Text(s.titel) }, leadingIcon = { if (s == sort) Icon(Icons.Filled.Check, null) },
                                    onClick = { sort = s; ui.edit().putInt("kalSortierung", s.ordinal).apply(); sortMenue = false })
                            }
                        }
                    }
                    RundKnopf(Icons.Filled.Add, "${bereich.titel} hinzufügen") {
                        when (bereich) {
                            Bereich.KALMAT -> a.neuesGeraet(ort)
                            Bereich.FEUER -> a.neuerFeuerloescher(ort)
                            Bereich.FAHRZEUGE -> a.fahrzeugAnlegen(ort)
                            Bereich.PRUEFUNGEN -> a.neuePruefung(ort)
                        }
                    }
                }
            }
        }
        if (festerBereich == null) item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(P.farben.fuellung).padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Bereich.entries.forEach { b ->
                    val an = b == bereichWahl
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(9.dp)).background(if (an) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable(onClickLabel = b.titel) { bereichWahl = b; suche = ""; ui.edit().putInt("bestandBereich", b.ordinal).apply() }
                            .heightIn(min = 48.dp).padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        Icon(b.symbol, b.titel, tint = if (an) P.farben.akzent else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        if (an) Text(b.titel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = P.farben.akzent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp).clip(RoundedCornerShape(10.dp)).background(P.farben.fuellung).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                androidx.compose.foundation.text.BasicTextField(
                    suche, { suche = it }, singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(P.farben.akzent),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 11.dp),
                    decorationBox = { inner ->
                        if (suche.isEmpty()) Text(if (bereich == Bereich.FAHRZEUGE) "Kennzeichen oder Name" else "Name oder Nummer",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
                        inner()
                    }
                )
                if (suche.isNotEmpty()) Icon(Icons.Filled.Close, "Leeren", modifier = Modifier.clickable { suche = "" })
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
        if (liste.isEmpty()) item {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(if (suche.isEmpty()) "Noch nichts angelegt – mit + hinzufügen." else "Nichts gefunden", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (bereich == Bereich.KALMAT && sort != KalSortierung.FAELLIGKEIT) kartenGruppe(liste, pfeil = { it.art == EintragArt.FAHRZEUG })
        else zeitGruppen(liste, pfeil = { it.art == EintragArt.FAHRZEUG })
        item { Hinweis(if (bereich == Bereich.FEUER || bereich == Bereich.PRUEFUNGEN) "Wischen: geprüft / Prüfdatum · lange drücken: Eingesteuert / Abgegeben" else "Zeile wischen oder lange drücken für mehr Aktionen") }
    }
}

// ---------------------------------------------------------------------------------------------
// Fahrzeug mit Fristen
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FahrzeugSeite(id: String, onZurueck: (() -> Unit)?) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val v = store.daten.fahrzeuge.firstOrNull { it.id == id }
    if (v == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Fahrzeug nicht gefunden", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val aktive = v.fristen.filter { it.aktiv }
    val st = v.standort
    var menue by remember { mutableStateOf(false) }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp)) {
        if (onZurueck != null) item {
            Row(Modifier.clickable(onClick = onZurueck).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ChevronLeft, null, tint = P.farben.akzent)
                Text("Zurück", color = P.farben.akzent, fontSize = 17.sp)
            }
        }
        item {
            GrosserTitel(v.name, listOf(v.kennzeichen, v.lagerort, if (st.amLagerort) "am Lagerort" else st.ort).filter { it.isNotEmpty() }.joinToString(" · ")) {
                Box {
                    RundKnopf(Icons.Filled.MoreHoriz, "Mehr") { menue = true }
                    DropdownMenu(menue, { menue = false }) {
                        DropdownMenuItem(text = { Text("Bearbeiten") }, onClick = { menue = false; a.fahrzeugEdit = v })
                        DropdownMenuItem(text = { Text("Als PDF teilen") }, onClick = {
                            menue = false
                            imHintergrund { val f = Export.pdf(ctx, Export.fahrzeug(v)); Handler(Looper.getMainLooper()).post { Export.teilen(ctx, f) } }
                        })
                        DropdownMenuItem(text = { Text("Löschen", color = P.farben.ziegelrot) }, onClick = { menue = false; a.loeschenFahrzeug = v })
                    }
                }
            }
        }
        item {
            val bild = produceState<android.graphics.Bitmap?>(null, v.id, store.fotoVersion) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Fotos.laden(ctx, v.id, 1200) }
            }.value
            if (bild != null) androidx.compose.foundation.Image(bild.asImageBitmap(), "Foto ${v.name}",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.padding(top = 8.dp).fillMaxWidth().height(220.dp).clip(RoundedCornerShape(14.dp)).clickable { a.fahrzeugEdit = v })
        }
        if (v.bemerkung.isNotEmpty()) item { Text(v.bemerkung, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
        if (aktive.isNotEmpty()) item {
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                aktive.sortedBy { v.sortIndex(it) }.forEach { fr ->
                    Plakette(plaketteText(v, fr), v.status(fr)) { a.fristEdit = v to fr }
                }
            }
        }
        if (v.betriebsstunden) item {
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                    .clickable { a.stundenFahrzeug = v }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Speed, null, tint = P.farben.akzent)
                Text("  Stundenzähler", fontSize = 16.sp, modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(stundenText(v.stundenStand), fontWeight = FontWeight.SemiBold)
                    Text(v.stundenDatum?.let { "Stand ${fmtDatum(it)}" } ?: "noch nicht eingetragen", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Filled.Edit, "Stand eingeben", tint = P.farben.akzent, modifier = Modifier.padding(start = 8.dp).size(18.dp))
            }
        }
        if (v.betriebsstunden) item { Hinweis("Antippen, um den aktuellen Stand einzutragen. Ab ${v.stundenVorlauf} h vorher gilt eine Stunden-Frist als fällig.") }
        item { Spacer(Modifier.height(8.dp)) }
        if (aktive.isEmpty()) item { Hinweis("Keine Fristen aktiv – über ⋯ → Bearbeiten einschalten.") }
        kartenGruppe(aktive.map { eintragVon(v, it, true) }) { e -> e.frist?.let { a.fristEdit = v to it } }
        item { Hinweis("Eine höhere F-Frist schließt die kleineren ein (F5 → F4 … F1). Antippen ändert das Prüfdatum.") }
        item {
            // Fristen gesammelt: F-Stufe (inkl. kleinerer) + DGUV3/UVV/SP/CO einzeln
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FahrzeugKnopf("Erledigt …", true, Modifier.fillMaxWidth()) { a.fristenBogen = FristenBogenZiel(v, BogenModus.ERLEDIGT) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FahrzeugKnopf("Eingesteuert …", false, Modifier.weight(1f)) { a.fristenBogen = FristenBogenZiel(v, BogenModus.EINSTEUERN) }
                    FahrzeugKnopf("Abgegeben …", false, Modifier.weight(1f)) { a.fristAbgabe = v to null }
                }
            }
        }
    }
}

/** Kapsel-Knopf auf der Fahrzeug-Seite */
@Composable
private fun FahrzeugKnopf(text: String, gefuellt: Boolean, mod: Modifier, klick: () -> Unit) {
    Box(
        mod.heightIn(min = 50.dp).clip(RoundedCornerShape(50)).background(if (gefuellt) P.farben.akzent else P.farben.fuellung).clickable(onClick = klick),
        contentAlignment = Alignment.Center
    ) { Text(text, color = if (gefuellt) P.farben.aufAkzent else P.farben.akzent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
}

/** „F3 −9“ → „F3, seit 9 Monaten überfällig“ (für TalkBack) */
fun plaketteVorlesen(text: String): String {
    val teile = text.split(" ", limit = 2)
    if (teile.size != 2) return text
    val n = teile[1].replace("−", "-").toIntOrNull() ?: return text
    return when {
        n < 0 -> "${teile[0]}, seit ${-n} ${if (n == -1) "Monat" else "Monaten"} überfällig"
        n == 0 -> "${teile[0]}, diesen Monat fällig"
        else -> "${teile[0]}, fällig in $n ${if (n == 1) "Monat" else "Monaten"}"
    }
}
