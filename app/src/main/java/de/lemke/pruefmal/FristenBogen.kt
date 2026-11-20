package de.lemke.pruefmal

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Fahrzeug: Fristen gesammelt abgeben / einsteuern / als erledigt eintragen.
// F-Fristen sind gestuft (F5 schließt F4 … F1 ein), DGUV3, UVV, SP, CO, TMP … werden einzeln gewählt.

enum class BogenModus { EINSTEUERN, ERLEDIGT }

data class FristenBogenZiel(val fahrzeug: Fahrzeug, val modus: BogenModus, val start: String? = null)

data class FristenWahl(val fStufe: Int = 0, val andere: Set<String> = emptySet()) {
    val leer get() = fStufe == 0 && andere.isEmpty()

    fun ids(v: Fahrzeug): List<String> =
        (if (fStufe > 0) fFristen(v).filter { (Frist.fStufe(it.id) ?: 0) <= fStufe }.map { it.id } else emptyList()) +
            einzelne(v).filter { it.id in andere }.map { it.id }

    fun kurz(v: Fahrzeug): String =
        ((if (fStufe > 0) listOf("F$fStufe") else emptyList()) + einzelne(v).filter { it.id in andere }.map { fristName(it.id) }).joinToString(", ")

    companion object {
        fun fFristen(v: Fahrzeug) = v.fristen.filter { it.aktiv && Frist.fStufe(it.id) != null }.sortedBy { Frist.fStufe(it.id) }
        fun einzelne(v: Fahrzeug) = v.fristen.filter { it.aktiv && Frist.fStufe(it.id) == null }.sortedBy { v.sortIndex(it) }

        /** Vorauswahl aus allen aktiven Fristen, auf die [passt] zutrifft (plus [start]) */
        fun aus(v: Fahrzeug, start: String?, passt: (Frist) -> Boolean): FristenWahl {
            var f = 0
            val a = mutableSetOf<String>()
            v.fristen.filter { it.aktiv && (passt(it) || it.id == start) }.forEach { fr ->
                val s = Frist.fStufe(fr.id)
                if (s != null) f = maxOf(f, s) else a += fr.id
            }
            return FristenWahl(f, a)
        }
    }
}

/** Auswahl-Bausteine: F-Stufe als Chips, weitere Prüfungen als Häkchen */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FristenWahlAuswahl(v: Fahrzeug, wahl: FristenWahl, onWahl: (FristenWahl) -> Unit) {
    val fs = FristenWahl.fFristen(v)
    val einzeln = FristenWahl.einzelne(v)
    if (fs.isNotEmpty()) {
        Text("F-Frist", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(wahl.fStufe == 0, { onWahl(wahl.copy(fStufe = 0)) }, label = { Text("keine") })
            fs.forEach { fr ->
                val s = Frist.fStufe(fr.id) ?: 0
                FilterChip(wahl.fStufe == s, { onWahl(wahl.copy(fStufe = s)) }, label = { Text(fr.id) })
            }
        }
        Text(if (wahl.fStufe > 1) (wahl.fStufe - 1 downTo 1).joinToString(", ") { "F$it" } + " eingeschlossen."
             else "Eine höhere F-Frist schließt die kleineren ein.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (einzeln.isNotEmpty()) {
        Text("Weitere Prüfungen", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
        einzeln.forEach { fr ->
            val an = fr.id in wahl.andere
            Row(Modifier.fillMaxWidth().clickable { onWahl(wahl.copy(andere = if (an) wahl.andere - fr.id else wahl.andere + fr.id)) },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(an, { onWahl(wahl.copy(andere = if (it) wahl.andere + fr.id else wahl.andere - fr.id)) })
                Text(fristName(fr.id), fontWeight = FontWeight.SemiBold)
                Text("  ${Frist.intervallText(fr.intervall)}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun FristenBogenDialog(ziel: FristenBogenZiel, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val v = store.daten.fahrzeuge.firstOrNull { it.id == ziel.fahrzeug.id } ?: ziel.fahrzeug
    var wahl by remember {
        mutableStateOf(
            if (ziel.modus == BogenModus.EINSTEUERN) FristenWahl.aus(v, ziel.start) { it.eingesteuertAm != null }
            else FristenWahl.aus(v, ziel.start) { it.abgegebenAm != null || it.eingesteuertAm != null }
        )
    }
    var monat by remember { mutableStateOf<YM?>(YM.now()) }
    var jeEinzeln by remember { mutableStateOf(false) }
    var einzelMonate by remember { mutableStateOf(mapOf<String, YM?>()) }
    val koepfe = (if (wahl.fStufe > 0) listOf("F${wahl.fStufe}") else emptyList()) +
        FristenWahl.einzelne(v).filter { it.id in wahl.andere }.map { it.id }
    val stundenFristen = wahl.ids(v).mapNotNull { id -> v.fristen.firstOrNull { it.id == id } }.filter { v.zaehltStunden(it) }

    fun sichern() {
        val gewaehlt = wahl.ids(v).toSet()
        if (ziel.modus == BogenModus.EINSTEUERN) {
            v.fristen.filter { it.aktiv }.forEach { fr ->
                val an = fr.id in gewaehlt
                if (an != (fr.eingesteuertAm != null))
                    store.fristSpeichern(v.id, fr.copy(eingesteuertAm = if (an) System.currentTimeMillis() else null))
            }
            a.meldung(if (wahl.leer) "Einsteuerung aufgehoben · ${v.name}" else "Eingesteuert: ${wahl.kurz(v)} · ${v.name}")
        } else {
            val standard = monat ?: return
            // kleinste F-Stufe zuerst, damit die Kaskade nichts überschreibt
            v.fristen.filter { it.id in gewaehlt }.sortedBy { Frist.fStufe(it.id) ?: 99 }.forEach { fr ->
                val kopf = if (Frist.fStufe(fr.id) != null) "F${wahl.fStufe}" else fr.id
                val m = if (jeEinzeln) einzelMonate[kopf] ?: standard else standard
                var neu = fr.copy(letzte = m, naechste = m.adding(fr.intervall), eingesteuertAm = null, abgegebenAm = null,
                    abgabeOrt = "", abgabeLat = null, abgabeLon = null)
                val stand = v.stundenStand
                if (v.zaehltStunden(fr) && stand != null)
                    neu = neu.copy(letzteStunden = stand, naechsteStunden = fr.stundenIntervall?.let { stand + it } ?: neu.naechsteStunden)
                store.fristSpeichern(v.id, neu)
            }
            a.meldung("Erledigt: ${wahl.kurz(v)} · ${v.name}")
        }
        onFertig()
    }

    AlertDialog(
        onDismissRequest = onFertig,
        title = { Text(if (ziel.modus == BogenModus.ERLEDIGT) "Erledigt – ${v.name}" else "Eingesteuert – ${v.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FristenWahlAuswahl(v, wahl) { wahl = it }
                if (ziel.modus == BogenModus.ERLEDIGT) {
                    Text("Prüfdatum", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    MonatFeld("Erledigt im", monat) { monat = it }
                    Row(Modifier.fillMaxWidth().clickable { jeEinzeln = !jeEinzeln }, verticalAlignment = Alignment.CenterVertically) {
                        Text("Datum je Prüfung", modifier = Modifier.weight(1f))
                        Switch(jeEinzeln, { jeEinzeln = it })
                    }
                    if (jeEinzeln) koepfe.forEach { k ->
                        MonatFeld(fristName(k), if (einzelMonate.containsKey(k)) einzelMonate[k] else monat) { einzelMonate = einzelMonate + (k to it) }
                    }
                    Text(
                        when {
                            stundenFristen.isEmpty() -> "Nächste Prüfung = Datum + Intervall der jeweiligen Frist. Abgabe und Einsteuerung werden aufgehoben."
                            v.stundenStand != null -> "Stunden-Fristen (${stundenFristen.joinToString(", ") { it.id }}) werden mit dem aktuellen Stand ${stundenText(v.stundenStand)} eingetragen."
                            else -> "Für Stunden-Fristen (${stundenFristen.joinToString(", ") { it.id }}) fehlt der Stundenstand – bitte zuerst eintragen."
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::sichern, enabled = ziel.modus == BogenModus.EINSTEUERN || (!wahl.leer && monat != null)) {
                Text("Sichern", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onFertig) { Text("Abbrechen") } }
    )
}
