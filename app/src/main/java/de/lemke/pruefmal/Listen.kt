package de.lemke.pruefmal

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------------------------------------
// Gemeinsame Bausteine
// ---------------------------------------------------------------------------------------------

@Composable
fun Suchfeld(text: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        text, onChange, singleLine = true, placeholder = { Text("Suchen") },
        leadingIcon = { Icon(Icons.Filled.Search, null) },
        trailingIcon = { if (text.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Filled.Close, "Leeren") } },
        shape = RoundedCornerShape(50), modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun LeerHinweis(icon: androidx.compose.ui.graphics.vector.ImageVector, titel: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), modifier = Modifier.size(52.dp))
        Text(titel, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Kachelreihe; scrollt waagerecht auf schmalen Displays */
@Composable
fun KachelReihe(inhalt: @Composable RowScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 520.dp) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = inhalt)
        else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = inhalt)
    }
}

@Composable
private fun RowScope.KachelZelle(breit: Boolean, titel: String, zahl: Int, farbe: Color, gew: Boolean, onClick: () -> Unit) {
    Kachel(titel, zahl, farbe, gew, if (breit) Modifier.weight(1f) else Modifier.widthIn(min = 96.dp), onClick)
}

@Composable
fun RowScope.KopfZelle(text: String, gewicht: Float, aktiv: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.weight(gewicht).then(if (onClick != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick) else Modifier).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            color = if (aktiv) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        if (onClick != null) Icon(if (aktiv) Icons.Filled.ArrowUpward else Icons.Filled.UnfoldMore, null,
            tint = if (aktiv) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
    }
}

@Composable
fun RowScope.Zelle(text: String, gewicht: Float, fett: Boolean = false, farbe: Color = Color.Unspecified) {
    Text(text.ifEmpty { "–" }, Modifier.weight(gewicht).padding(end = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
        fontWeight = if (fett) FontWeight.SemiBold else FontWeight.Normal, color = farbe, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun FotoMini(id: String, groesse: Dp, onTap: (Bitmap) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val bild by produceState<Bitmap?>(null, id, store.fotoVersion) { value = withContext(Dispatchers.IO) { Fotos.vorschau(ctx, id) } }
    Box(
        Modifier.size(groesse).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .then(if (bild != null) Modifier.clickable { bild?.let(onTap) } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        val b = bild
        if (b != null) Image(b.asImageBitmap(), "Foto", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Filled.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f), modifier = Modifier.size(groesse * 0.45f))
    }
}

/** Zeile mit Wischen-zum-Löschen (fragt nach) */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WischZeile(onLoeschen: () -> Unit, inhalt: @Composable () -> Unit) {
    val zustand = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v == SwipeToDismissBoxValue.EndToStart) onLoeschen()
        false
    })
    SwipeToDismissBox(
        zustand, enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).background(P.farben.ziegelrot).padding(end = 20.dp), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Filled.Delete, "Löschen", tint = Color.White)
            }
        }
    ) { inhalt() }
}

// ---------------------------------------------------------------------------------------------
// Kal-Mat
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KalMatListe(ort: String, onBearbeiten: (Geraet) -> Unit, onFoto: (String) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val alle = store.daten.geraete.filter { it.lagerort == ort }
    var suche by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var sortierung by rememberSaveable { mutableStateOf("") }
    var abgabe by remember { mutableStateOf<Geraet?>(null) }
    var loeschen by remember { mutableStateOf<Geraet?>(null) }

    val q = suche.trim().lowercase()
    var liste = alle.filter { g ->
        when (filter) {
            1 -> g.status == Status.FAELLIG
            2 -> g.status == Status.UEBERFAELLIG
            3 -> g.status == Status.ABGEGEBEN
            else -> true
        } && (q.isEmpty() || listOf(g.materialtext, g.versorgNr, g.serialNr, g.equipmentNr, g.bemerkung, g.abgabeOrt).any { it.lowercase().contains(q) })
    }
    liste = when (sortierung) {
        "mat" -> liste.sortedBy { it.versorgNr.lowercase() }
        "sn" -> liste.sortedBy { it.serialNr.lowercase() }
        "equ" -> liste.sortedBy { it.equipmentNr.lowercase() }
        else -> liste.sortedWith(compareBy({ it.status == Status.ABGEGEBEN }, { it.naechstePruefung?.index ?: Int.MAX_VALUE }, { it.materialtext }))
    }
    fun sort(k: String) { sortierung = if (sortierung == k) "" else k }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val breit = maxWidth >= 760.dp
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                KachelReihe {
                    val b = this@BoxWithConstraints.maxWidth >= 520.dp
                    KachelZelle(b, "Gesamt", alle.size, MaterialTheme.colorScheme.primary, filter == 0) { filter = 0 }
                    KachelZelle(b, "Fällig", alle.count { it.status == Status.FAELLIG }, P.farben.ocker, filter == 1) { filter = if (filter == 1) 0 else 1 }
                    KachelZelle(b, "Überfällig", alle.count { it.status == Status.UEBERFAELLIG }, P.farben.ziegelrot, filter == 2) { filter = if (filter == 2) 0 else 2 }
                    KachelZelle(b, "Abgegeben", alle.count { it.status == Status.ABGEGEBEN }, P.farben.stahlblau, filter == 3) { filter = if (filter == 3) 0 else 3 }
                }
            }
            item { Suchfeld(suche, { suche = it }, Modifier.padding(vertical = 4.dp)) }
            if (breit) item {
                Row(Modifier.fillMaxWidth().padding(start = 64.dp, end = 8.dp)) {
                    KopfZelle("Materialtext", 2.2f)
                    KopfZelle("MatNr", 1.1f, sortierung == "mat", { sort("mat") })
                    KopfZelle("SerialNr.", 1.1f, sortierung == "sn", { sort("sn") })
                    KopfZelle("Equipment", 1.1f, sortierung == "equ", { sort("equ") })
                    KopfZelle("Menge", 0.6f)
                    KopfZelle("Letzte", 0.6f)
                    KopfZelle("Nächste", 0.6f)
                    KopfZelle("Status", 1.3f)
                    Spacer(Modifier.width(104.dp))
                }
            } else item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Sortieren:", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf("mat" to "MatNr", "sn" to "SN", "equ" to "Equipment").forEach { (k, t) ->
                        FilterChip(sortierung == k, { sort(k) }, label = { Text(t, fontSize = 12.sp) })
                    }
                }
            }
            if (liste.isEmpty()) item {
                if (alle.isEmpty()) LeerHinweis(Icons.Filled.Inventory2, "Noch kein Kal-Mat", "Mit + legst du Material an oder importierst eine Liste über das Menü.")
                else LeerHinweis(Icons.Filled.SearchOff, "Nichts gefunden", "Filter oder Suche anpassen.")
            }
            items(liste, key = { it.id }) { g ->
                val knopf: () -> Unit = {
                    if (g.abgegebenAm == null) abgabe = g
                    else {
                        val neu = g.copy(abgegebenAm = null, abgabeOrt = "")
                        store.speichern(neu)
                        onBearbeiten(neu)          // zurück → neues Prüfdatum eintragen
                    }
                }
                WischZeile({ loeschen = g }) {
                    Karte(Modifier.combinedClickable(onClick = { onBearbeiten(g) }, onLongClick = { loeschen = g })) {
                        Row(Modifier.height(IntrinsicSize.Min).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusStreifen(g.status)
                            Spacer(Modifier.width(8.dp))
                            FotoMini(g.id, if (breit) 44.dp else 52.dp) { onFoto(g.id) }
                            Spacer(Modifier.width(10.dp))
                            if (breit) {
                                Zelle(g.titel, 2.2f, fett = true)
                                Zelle(g.versorgNr, 1.1f)
                                Zelle(g.serialNr, 1.1f)
                                Zelle(g.equipmentNr, 1.1f)
                                Zelle("${g.menge} ${g.me}", 0.6f)
                                Zelle(g.letztePruefung?.short ?: "", 0.6f)
                                Zelle(g.naechstePruefung?.short ?: "", 0.6f, fett = true)
                                StatusMitOrt(g.status, g.abgegebenAm, g.abgabeOrt, Modifier.weight(1.3f))
                                Box(Modifier.width(104.dp), contentAlignment = Alignment.CenterEnd) {
                                    AktionsKnopf(if (g.abgegebenAm != null) "Zurück" else "Abgegeben", g.abgegebenAm != null, P.farben.stahlblau, knopf)
                                }
                            } else {
                                Column(Modifier.weight(1f)) {
                                    Text(g.titel, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val nr = listOfNotNull(
                                        g.versorgNr.takeIf { it.isNotEmpty() }?.let { "MatNr $it" },
                                        g.serialNr.takeIf { it.isNotEmpty() }?.let { "SN $it" },
                                        g.equipmentNr.takeIf { it.isNotEmpty() }?.let { "Equip $it" }
                                    ).joinToString(" · ")
                                    if (nr.isNotEmpty()) Text(nr, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Letzte ${g.letztePruefung?.short ?: "–"}  ·  Nächste ${g.naechstePruefung?.short ?: "–"}",
                                        style = MaterialTheme.typography.bodySmall)
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                                        StatusMitOrt(g.status, g.abgegebenAm, g.abgabeOrt, Modifier.weight(1f))
                                        AktionsKnopf(if (g.abgegebenAm != null) "Zurück" else "Abgegeben", g.abgegebenAm != null, P.farben.stahlblau, knopf)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    abgabe?.let { g ->
        AbgabeDialog({ o -> store.speichern(g.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = o)); abgabe = null }, { abgabe = null })
    }
    loeschen?.let { g ->
        BestaetigenDialog("Material löschen?", "„${g.titel}“ wird endgültig gelöscht.", "Löschen", { store.loeschen(g); loeschen = null }, { loeschen = null })
    }
}

// ---------------------------------------------------------------------------------------------
// Feuerlöscher
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeuerListe(ort: String, onBearbeiten: (Feuerloescher) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val alle = store.daten.feuerloescher.filter { it.lagerort == ort }
    var suche by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var abgabe by remember { mutableStateOf<Feuerloescher?>(null) }
    var loeschen by remember { mutableStateOf<Feuerloescher?>(null) }
    val q = suche.trim().lowercase()
    val liste = alle.filter { f ->
        when (filter) { 1 -> f.status == Status.FAELLIG; 2 -> f.status == Status.UEBERFAELLIG; 3 -> f.status == Status.ABGEGEBEN; else -> true } &&
            (q.isEmpty() || listOf(f.bezeichnung, f.standort, f.nummer, f.bemerkung).any { it.lowercase().contains(q) })
    }.sortedWith(compareBy({ it.status == Status.ABGEGEBEN }, { it.naechstePruefung?.index ?: Int.MAX_VALUE }, { it.standort }))

    /** Nach Aufheben beider Markierungen → Prüfdatum eintragen */
    fun setzen(alt: Feuerloescher, neu: Feuerloescher) {
        store.feuerSpeichern(neu)
        if ((alt.eingesteuertAm != null || alt.abgegebenAm != null) && neu.eingesteuertAm == null && neu.abgegebenAm == null) onBearbeiten(neu)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val breit = maxWidth >= 720.dp
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                KachelReihe {
                    val b = this@BoxWithConstraints.maxWidth >= 520.dp
                    KachelZelle(b, "Gesamt", alle.size, MaterialTheme.colorScheme.primary, filter == 0) { filter = 0 }
                    KachelZelle(b, "Fällig", alle.count { it.status == Status.FAELLIG }, P.farben.ocker, filter == 1) { filter = if (filter == 1) 0 else 1 }
                    KachelZelle(b, "Überfällig", alle.count { it.status == Status.UEBERFAELLIG }, P.farben.ziegelrot, filter == 2) { filter = if (filter == 2) 0 else 2 }
                    KachelZelle(b, "Abgegeben", alle.count { it.status == Status.ABGEGEBEN }, P.farben.stahlblau, filter == 3) { filter = if (filter == 3) 0 else 3 }
                }
            }
            item { Suchfeld(suche, { suche = it }, Modifier.padding(vertical = 4.dp)) }
            if (liste.isEmpty()) item {
                if (alle.isEmpty()) LeerHinweis(Icons.Filled.LocalFireDepartment, "Noch keine Feuerlöscher", "Mit + anlegen – Prüfung alle 2 Jahre.")
                else LeerHinweis(Icons.Filled.SearchOff, "Nichts gefunden", "Filter oder Suche anpassen.")
            }
            items(liste, key = { it.id }) { f ->
                val ein: () -> Unit = { setzen(f, f.copy(eingesteuertAm = if (f.eingesteuertAm == null) System.currentTimeMillis() else null)) }
                val abg: () -> Unit = { if (f.abgegebenAm == null) abgabe = f else setzen(f, f.copy(abgegebenAm = null, abgabeOrt = "")) }
                val knoepfe = @Composable {
                    AktionsKnopf(f.eingesteuertAm?.let { "Eingesteuert ${fmtDatum(it)}" } ?: "Eingesteuert", f.eingesteuertAm != null, P.farben.ocker, ein)
                    Spacer(Modifier.width(6.dp))
                    AktionsKnopf(f.abgegebenAm?.let { "Abgegeben ${fmtDatum(it)}" } ?: "Abgegeben", f.abgegebenAm != null, P.farben.stahlblau, abg)
                }
                WischZeile({ loeschen = f }) {
                    Karte(Modifier.combinedClickable(onClick = { onBearbeiten(f) }, onLongClick = { loeschen = f })) {
                        Row(Modifier.height(IntrinsicSize.Min).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusStreifen(f.status)
                            Spacer(Modifier.width(10.dp))
                            if (breit) {
                                Zelle(f.titel, 1.4f, fett = true)
                                Zelle(f.standort, 1.4f)
                                Zelle(f.nummer, 0.7f)
                                Zelle(f.letztePruefung?.short ?: "", 0.6f)
                                Zelle(f.naechstePruefung?.short ?: "", 0.6f, fett = true)
                                StatusMitOrt(f.status, f.abgegebenAm, f.abgabeOrt, Modifier.weight(1.2f))
                                knoepfe()
                            } else {
                                Column(Modifier.weight(1f)) {
                                    Text(f.titel, fontWeight = FontWeight.SemiBold)
                                    val z = listOf(f.standort, if (f.nummer.isEmpty()) "" else "Nr ${f.nummer}").filter { it.isNotEmpty() }.joinToString(" · ")
                                    if (z.isNotEmpty()) Text(z, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Letzte ${f.letztePruefung?.short ?: "–"}  ·  Nächste ${f.naechstePruefung?.short ?: "–"}", style = MaterialTheme.typography.bodySmall)
                                    StatusMitOrt(f.status, f.abgegebenAm, f.abgabeOrt, Modifier.padding(top = 2.dp))
                                    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) { knoepfe() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    abgabe?.let { f ->
        AbgabeDialog({ o -> store.feuerSpeichern(f.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = o)); abgabe = null }, { abgabe = null })
    }
    loeschen?.let { f ->
        BestaetigenDialog("Feuerlöscher löschen?", "„${f.titel}“ wird endgültig gelöscht.", "Löschen", { store.feuerLoeschen(f); loeschen = null }, { loeschen = null })
    }
}

// ---------------------------------------------------------------------------------------------
// Fahrzeug
// ---------------------------------------------------------------------------------------------

@Composable
fun FahrzeugAnsicht(fz: Fahrzeug, onBearbeiten: () -> Unit, onFrist: (Frist) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var abgabe by remember { mutableStateOf<Frist?>(null) }
    val aktive = fz.fristen.filter { it.aktiv }

    fun setzen(alt: Frist, neu: Frist) {
        store.fristSpeichern(fz.id, neu)
        if ((alt.eingesteuertAm != null || alt.abgegebenAm != null) && neu.eingesteuertAm == null && neu.abgegebenAm == null) onFrist(neu)
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val breit = maxWidth >= 700.dp
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Karte {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.LocalShipping, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(fz.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            if (fz.kennzeichen.isNotEmpty()) Text(fz.kennzeichen, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (fz.bemerkung.isNotEmpty()) Text(fz.bemerkung, style = MaterialTheme.typography.bodySmall)
                            val st = fz.standort
                            if (!st.amLagerort) Text("Standort: ${st.ort} · seit ${st.seit?.let { fmtDatum(it) } ?: "–"}",
                                color = P.farben.stahlblau, style = MaterialTheme.typography.bodySmall)
                        }
                        val n = fz.faelligAnzahl
                        if (n > 0) Text("$n fällig", color = P.farben.ocker, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 8.dp))
                        IconButton(onClick = onBearbeiten) { Icon(Icons.Filled.Edit, "Fahrzeug bearbeiten") }
                    }
                }
            }
            if (breit) item {
                Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 6.dp)) {
                    KopfZelle("Frist", 0.7f)
                    KopfZelle("Intervall", 1.1f)
                    KopfZelle("Letzte", 0.7f)
                    KopfZelle("Nächste", 0.7f)
                    KopfZelle("Status", 1.2f)
                    Spacer(Modifier.width(290.dp))
                }
            }
            if (aktive.isNotEmpty()) item {
                Text("Eine erledigte F-Frist setzt die kleineren mit (F5 → F4 … F1).", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            }
            if (aktive.isEmpty()) item { LeerHinweis(Icons.Filled.EventBusy, "Keine aktiven Fristen", "Über ✎ Fristen einschalten.") }
            items(aktive, key = { it.id }) { fr ->
                val ein: () -> Unit = { setzen(fr, fr.copy(eingesteuertAm = if (fr.eingesteuertAm == null) System.currentTimeMillis() else null)) }
                val abg: () -> Unit = { if (fr.abgegebenAm == null) abgabe = fr else setzen(fr, fr.copy(abgegebenAm = null, abgabeOrt = "")) }
                val knoepfe = @Composable {
                    AktionsKnopf(fr.eingesteuertAm?.let { "Eingesteuert ${fmtDatum(it)}" } ?: "Eingesteuert", fr.eingesteuertAm != null, P.farben.ocker, ein)
                    Spacer(Modifier.width(6.dp))
                    AktionsKnopf(fr.abgegebenAm?.let { "Abgegeben ${fmtDatum(it)}" } ?: "Abgegeben", fr.abgegebenAm != null, P.farben.stahlblau, abg)
                }
                Karte(Modifier.clickable { onFrist(fr) }) {
                    Row(Modifier.height(IntrinsicSize.Min).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusStreifen(fr.status)
                        Spacer(Modifier.width(10.dp))
                        if (breit) {
                            Zelle(fristName(fr.id), 0.9f, fett = true)
                            Zelle(Frist.intervallText(fr.intervall), 1.1f)
                            Zelle(fr.letzte?.short ?: "", 0.7f)
                            Zelle(fr.naechste?.short ?: "", 0.7f, fett = true)
                            StatusMitOrt(fr.status, fr.abgegebenAm, fr.abgabeOrt, Modifier.weight(1.2f))
                            Row(Modifier.width(290.dp), horizontalArrangement = Arrangement.End) { knoepfe() }
                        } else {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(fristName(fr.id), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                                    Text("  ${Frist.intervallText(fr.intervall)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                    StatusMitOrt(fr.status, fr.abgegebenAm, fr.abgabeOrt)
                                }
                                Text("Letzte ${fr.letzte?.short ?: "–"}  ·  Nächste ${fr.naechste?.short ?: "–"}", style = MaterialTheme.typography.bodySmall)
                                Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState())) { knoepfe() }
                            }
                        }
                    }
                }
            }
        }
    }
    abgabe?.let { fr -> FahrzeugAbgabeDialog(fz, fr) { abgabe = null } }
}

// ---------------------------------------------------------------------------------------------
// Prüfplan
// ---------------------------------------------------------------------------------------------

private val MONATSNAMEN = listOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")

@Composable
fun PlanAnsicht(ort: String, onZiel: (Ziel) -> Unit, onKalender: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var alleOrte by rememberSaveable { mutableStateOf(false) }
    var gewaehlt by rememberSaveable { mutableStateOf<Int?>(null) }   // Monatsindex, -1 = überfällig
    val daten = store.daten
    val termine = remember(daten, alleOrte, ort) { daten.termine(if (alleOrte) null else ort) }
    val jetzt = YM.now()
    val ueber = termine.filter { it.monat < jetzt }
    val monate = (0 until 12).map { jetzt.adding(it) }

    val sicht = when (val g = gewaehlt) {
        null -> termine
        -1 -> ueber
        else -> termine.filter { it.monat.index == g }
    }
    val gruppen = sicht.groupBy { if (it.monat < jetzt) -1 else it.monat.index }.toSortedMap()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val spalten = when { maxWidth >= 900.dp -> 6; maxWidth >= 560.dp -> 4; else -> 3 }
        LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    FilterChip(!alleOrte, { alleOrte = false }, label = { Text(ort) })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(alleOrte, { alleOrte = true }, label = { Text("Alle Lagerorte") })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onKalender) { Icon(Icons.Filled.Event, null); Text(" Kalender") }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (ueber.isNotEmpty()) {
                        MonatsKachel("Überfällig", "", ueber.size, P.farben.ziegelrot, gewaehlt == -1, Modifier.fillMaxWidth()) { gewaehlt = if (gewaehlt == -1) null else -1 }
                    }
                    monate.chunked(spalten).forEach { reihe ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            reihe.forEach { m ->
                                val n = termine.count { it.monat == m }
                                val farbe = when {
                                    n == 0 -> MaterialTheme.colorScheme.onSurfaceVariant
                                    m.index - jetzt.index <= 1 -> P.farben.ocker
                                    else -> MaterialTheme.colorScheme.primary
                                }
                                MonatsKachel(MONATSNAMEN[m.month - 1].take(3), "${m.year}", n, farbe, gewaehlt == m.index, Modifier.weight(1f)) {
                                    gewaehlt = if (gewaehlt == m.index) null else m.index
                                }
                            }
                            repeat(spalten - reihe.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if (sicht.isEmpty()) item { LeerHinweis(Icons.Filled.EventAvailable, "Keine Termine", if (gewaehlt != null) "In diesem Zeitraum ist nichts fällig." else "Trage Prüfdaten ein, dann erscheinen sie hier.") }
            gruppen.forEach { (k, liste) ->
                item(key = "k$k") {
                    val titel = if (k == -1) "Überfällig" else YM.fromIndex(k).let { "${MONATSNAMEN[it.month - 1]} ${it.year}" }
                    Text(titel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                        color = if (k == -1) P.farben.ziegelrot else MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                }
                items(liste, key = { it.id }) { t ->
                    Karte(Modifier.clickable { onZiel(t.ziel) }) {
                        Row(Modifier.height(IntrinsicSize.Min).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            StatusStreifen(t.status)
                            Icon(
                                when (t.art) { Art.KALMAT -> Symbole.kalmat; Art.FEUER -> Symbole.feuer; Art.FRIST -> Symbole.fahrzeug; Art.PRUEFUNG -> Symbole.pruefung },
                                null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 10.dp).size(20.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(t.titel, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val z = listOf(t.art.bereich, t.detail, if (alleOrte) t.lagerort else "").filter { it.isNotEmpty() }.joinToString(" · ")
                                Text(z, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(t.monat.short, fontWeight = FontWeight.SemiBold)
                                Text(statusText(t.status), color = statusFarbe(t.status), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonatsKachel(titel: String, unter: String, zahl: Int, farbe: Color, gew: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val form = RoundedCornerShape(12.dp)
    Row(
        modifier.clip(form)
            .background(if (gew) farbe.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(titel, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (unter.isNotEmpty()) Text(unter, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(if (zahl == 0) "–" else "$zahl", color = farbe, fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}
