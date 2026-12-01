package de.lemke.pruefmal

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

// MARK: Kleine Bausteine

@Composable
fun TextEingabeDialog(
    titel: String, hinweis: String = "", start: String = "", knopf: String = "OK",
    onFertig: (String) -> Unit, onAbbrechen: () -> Unit
) {
    var text by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onAbbrechen,
        title = { Text(titel) },
        text = {
            Column {
                if (hinweis.isNotEmpty()) Text(hinweis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(
                    text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                )
            }
        },
        confirmButton = { TextButton(onClick = { onFertig(text.trim()) }, enabled = text.isNotBlank()) { Text(knopf) } },
        dismissButton = { TextButton(onClick = onAbbrechen) { Text("Abbrechen") } }
    )
}

@Composable
fun BestaetigenDialog(titel: String, text: String, knopf: String, onJa: () -> Unit, onNein: () -> Unit) {
    AlertDialog(
        onDismissRequest = onNein,
        title = { Text(titel) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onJa) { Text(knopf, color = P.farben.ziegelrot) } },
        dismissButton = { TextButton(onClick = onNein) { Text("Abbrechen") } }
    )
}

/** Abgabe-Ort abfragen (leer erlaubt) */
@Composable
fun AbgabeDialog(onFertig: (String) -> Unit, onAbbrechen: () -> Unit) {
    var ort by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onAbbrechen,
        title = { Text("Abgegeben") },
        text = {
            Column {
                Text("Wo wurde es abgegeben?", modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(ort, { ort = it }, singleLine = true, label = { Text("Ort (optional)") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onFertig(ort.trim()) }) { Text("Abgegeben") } },
        dismissButton = { TextButton(onClick = onAbbrechen) { Text("Abbrechen") } }
    )
}

private val MONATE = listOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")

@Composable
fun MonatDialog(titel: String, start: YM?, onFertig: (YM?) -> Unit, onAbbrechen: () -> Unit) {
    var jahr by remember { mutableIntStateOf((start ?: YM.now()).year) }
    var monat by remember { mutableIntStateOf((start ?: YM.now()).month) }
    AlertDialog(
        onDismissRequest = onAbbrechen,
        title = { Text(titel) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = { jahr-- }) { Icon(Icons.Filled.ChevronLeft, "Jahr zurück") }
                    Text("$jahr", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    IconButton(onClick = { jahr++ }) { Icon(Icons.Filled.ChevronRight, "Jahr vor") }
                }
                for (r in 0 until 3) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in 0 until 4) {
                            val m = r * 4 + c + 1
                            val gew = m == monat
                            Box(
                                Modifier.weight(1f).padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (gew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { monat = m }.padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(MONATE[m - 1], color = if (gew) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onFertig(YM(jahr, monat)) }) { Text("Übernehmen") } },
        dismissButton = {
            Row {
                TextButton(onClick = { onFertig(null) }) { Text("Kein Datum") }
                TextButton(onClick = onAbbrechen) { Text("Abbrechen") }
            }
        }
    )
}

/** Zeile „Beschriftung … 04/27“, öffnet Monatsauswahl */
@Composable
fun MonatFeld(label: String, wert: YM?, onChange: (YM?) -> Unit) {
    var offen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { offen = true }.padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Text(wert?.short ?: "–", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Filled.CalendarMonth, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp).size(18.dp))
    }
    if (offen) MonatDialog(label, wert, { onChange(it); offen = false }, { offen = false })
}

@Composable
fun Feld(label: String, wert: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, zahl: Boolean = false, mehrzeilig: Boolean = false) {
    OutlinedTextField(
        wert, onChange, label = { Text(label) }, singleLine = !mehrzeilig, minLines = if (mehrzeilig) 2 else 1,
        modifier = modifier.fillMaxWidth().padding(vertical = 3.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (zahl) KeyboardType.Number else KeyboardType.Text,
            capitalization = if (zahl) KeyboardCapitalization.None else KeyboardCapitalization.Sentences
        )
    )
}

@Composable
fun Abschnitt(titel: String) {
    Text(
        titel.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
    )
}

/** true = Inhalt steht in der rechten Spalte (Tablet/Foldable) statt als Dialog */
val LokaleSpalte = androidx.compose.runtime.compositionLocalOf { false }

/** Wie AlertDialog – auf großen Bildschirmen aber direkt in der rechten Spalte */
@Composable
fun SpaltenDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null
) {
    if (!LokaleSpalte.current) {
        AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton, title = title, text = text)
        return
    }
    androidx.activity.compose.BackHandler(onBack = onDismissRequest)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        title?.let { ProvideTextStyle(MaterialTheme.typography.headlineSmall) { it() } }
        text?.let { ProvideTextStyle(MaterialTheme.typography.bodyMedium) { it() } }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            dismissButton?.invoke()
            confirmButton()
        }
    }
}

/** Vollbild-Dialog mit Kopfzeile Abbrechen / Titel / Sichern – auf großen Bildschirmen in der rechten Spalte */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorRahmen(
    titel: String, sichernAktiv: Boolean = true, onAbbrechen: () -> Unit, onSichern: () -> Unit,
    inhalt: @Composable ColumnScope.() -> Unit
) {
    if (LokaleSpalte.current) {
        androidx.activity.compose.BackHandler(onBack = onAbbrechen)
        EditorInhalt(titel, sichernAktiv, onAbbrechen, onSichern, inhalt)
        return
    }
    Dialog(onDismissRequest = onAbbrechen, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        EditorInhalt(titel, sichernAktiv, onAbbrechen, onSichern, inhalt)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorInhalt(
    titel: String, sichernAktiv: Boolean, onAbbrechen: () -> Unit, onSichern: () -> Unit,
    inhalt: @Composable ColumnScope.() -> Unit
) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text(titel, maxLines = 1) },
                    navigationIcon = { TextButton(onClick = onAbbrechen) { Text("Abbrechen") } },
                    actions = { TextButton(onClick = onSichern, enabled = sichernAktiv) { Text("Sichern", fontWeight = FontWeight.Bold) } },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background)
                )
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad).imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    content = inhalt
                )
            }
        }
}

// MARK: Foto

@Composable
fun FotoVollbild(bild: Bitmap, onSchliessen: () -> Unit) {
    var skala by remember { mutableFloatStateOf(1f) }
    var versatz by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var zug by remember { mutableFloatStateOf(0f) }
    Dialog(onDismissRequest = onSchliessen, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = (1f - abs(zug) / 900f).coerceIn(0.3f, 1f)))
                .pointerInput(Unit) {
                    // Loslassen beobachten: weit genug nach oben/unten gewischt → schließen
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed })
                        if (skala <= 1.01f && abs(zug) > 160f) onSchliessen() else zug = 0f
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        skala = (skala * zoom).coerceIn(1f, 5f)
                        if (skala > 1.01f) { versatz += pan; zug = 0f }
                        else { versatz = androidx.compose.ui.geometry.Offset.Zero; zug += pan.y }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bild.asImageBitmap(), "Foto", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = skala; scaleY = skala
                    translationX = versatz.x; translationY = versatz.y + zug
                }
            )
            IconButton(onClick = onSchliessen, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)) {
                Icon(Icons.Filled.Close, "Schließen", tint = Color.White)
            }
        }
    }
}

// MARK: Kal-Mat bearbeiten

@Composable
fun GeraetEditor(start: Geraet, neu: Boolean, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val d = store.daten
    var g by remember { mutableStateOf(start) }
    var fotoDa by remember { mutableStateOf(Fotos.datei(ctx, start.id).exists()) }
    var fotoGeaendert by remember { mutableStateOf(false) }
    var vorschau by remember { mutableStateOf<Bitmap?>(null) }
    var gross by remember { mutableStateOf(false) }
    var loeschenFrage by remember { mutableStateOf(false) }
    var abgabeFrage by remember { mutableStateOf(false) }
    var ortMenue by remember { mutableStateOf(false) }

    LaunchedEffect(fotoDa, fotoGeaendert) {
        vorschau = if (fotoDa) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Fotos.laden(ctx, g.id, 900) } else null
    }

    fun fotoUebernehmen(uri: Uri) {
        thread {
            val ok = Fotos.speichern(ctx, g.id, uri)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (ok) { fotoDa = true; fotoGeaendert = !fotoGeaendert; store.fotoGeaendert() }
            }
        }
    }
    val galerie = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::fotoUebernehmen) }
    var kameraUri by remember { mutableStateOf<Uri?>(null) }
    val kamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) kameraUri?.let(::fotoUebernehmen) }

    // Vorschläge: gleicher Materialtext ↔ MatNr aus vorhandenen Einträgen
    val bekannte = remember(d) { d.geraete.filter { it.materialtext.isNotEmpty() && it.versorgNr.isNotEmpty() }.distinctBy { it.materialtext + "|" + it.versorgNr } }
    val vorschlaege = remember(g.materialtext, g.versorgNr, bekannte) {
        val t = g.materialtext.trim().lowercase()
        val m = g.versorgNr.trim().lowercase()
        if (t.length < 2 && m.length < 2) emptyList()
        else bekannte.filter {
            (t.length >= 2 && it.materialtext.lowercase().contains(t) && !it.materialtext.equals(g.materialtext, true)) ||
                (m.length >= 2 && it.versorgNr.lowercase().startsWith(m) && it.versorgNr != g.versorgNr)
        }.take(4)
    }

    EditorRahmen(
        titel = if (neu) "Neues Material" else "Material bearbeiten",
        onAbbrechen = {
            if (neu && fotoDa) { Fotos.loeschen(ctx, g.id); store.fotoGeaendert() }
            onFertig()
        },
        onSichern = { store.speichern(g.copy(materialtext = g.materialtext.trim(), versorgNr = g.versorgNr.trim())); onFertig() }
    ) {
        Abschnitt("Lagerort")
        Box {
            OutlinedButton(onClick = { ortMenue = true }, modifier = Modifier.fillMaxWidth()) {
                Text(g.lagerort, modifier = Modifier.weight(1f)); Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(ortMenue, { ortMenue = false }) {
                d.lagerorte.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { g = g.copy(lagerort = o); ortMenue = false }) }
            }
        }

        Abschnitt("Material")
        Feld("Materialtext", g.materialtext, { v ->
            var n = g.copy(materialtext = v)
            if (g.versorgNr.isEmpty()) bekannte.firstOrNull { it.materialtext.equals(v.trim(), true) }?.let { n = n.copy(versorgNr = it.versorgNr) }
            g = n
        })
        Feld("MatNr", g.versorgNr, { v ->
            var n = g.copy(versorgNr = v)
            if (g.materialtext.isEmpty()) bekannte.firstOrNull { it.versorgNr == v.trim() }?.let { n = n.copy(materialtext = it.materialtext) }
            g = n
        })
        if (vorschlaege.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                vorschlaege.forEach { v ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { g = g.copy(materialtext = v.materialtext, versorgNr = v.versorgNr) }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        Text("  ${v.materialtext} · ${v.versorgNr}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Feld("SerialNr.", g.serialNr, { g = g.copy(serialNr = it) })
        Feld("Equipment-Nr", g.equipmentNr, { g = g.copy(equipmentNr = it) })
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Feld("Menge", g.menge, { g = g.copy(menge = it) }, Modifier.weight(1f), zahl = true)
            Feld("ME", g.me, { g = g.copy(me = it) }, Modifier.weight(1f))
        }

        Abschnitt("Prüfung")
        MonatFeld("Letzte Prüfung", g.letztePruefung) { v ->
            val alteVorschau = g.letztePruefung?.adding(12)
            g = g.copy(
                letztePruefung = v,
                naechstePruefung = if (v != null && (g.naechstePruefung == null || g.naechstePruefung == alteVorschau)) v.adding(12) else g.naechstePruefung
            )
        }
        MonatFeld("Nächste Prüfung", g.naechstePruefung) { g = g.copy(naechstePruefung = it) }
        Text(
            Erinnerungen.beschreibung(Daten(geraete = listOf(g.copy(abgegebenAm = null))).termine(null).firstOrNull()),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            AktionsKnopf(
                g.abgegebenAm?.let { "Abgegeben ${fmtDatum(it)}" } ?: "Abgegeben",
                g.abgegebenAm != null, P.farben.stahlblau
            ) {
                if (g.abgegebenAm != null) g = g.copy(abgegebenAm = null, abgabeOrt = "") else abgabeFrage = true
            }
            if (g.abgegebenAm != null && g.abgabeOrt.isNotEmpty()) Text("  ${g.abgabeOrt}", color = P.farben.stahlblau)
        }

        Abschnitt("Foto")
        vorschau?.let { b ->
            Image(
                b.asImageBitmap(), "Foto", contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).clickable { gross = true }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = { galerie.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Filled.PhotoLibrary, null); Text(" Galerie")
            }
            OutlinedButton(onClick = {
                val ordner = File(ctx.cacheDir, "kamera").apply { mkdirs() }
                val f = File(ordner, Fotos.dateiName(g.id))
                val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".dateien", f)
                kameraUri = u
                kamera.launch(u)
            }) { Icon(Icons.Filled.PhotoCamera, null); Text(" Kamera") }
            if (fotoDa) TextButton(onClick = { Fotos.loeschen(ctx, g.id); fotoDa = false; store.fotoGeaendert() }) {
                Text("Entfernen", color = P.farben.ziegelrot)
            }
        }

        Abschnitt("Bemerkungen")
        Feld("Bemerkungen", g.bemerkung, { g = g.copy(bemerkung = it) }, mehrzeilig = true)

        if (!neu) {
            TextButton(onClick = { loeschenFrage = true }, modifier = Modifier.padding(top = 16.dp, bottom = 24.dp)) {
                Icon(Icons.Filled.Delete, null, tint = P.farben.ziegelrot); Text(" Material löschen", color = P.farben.ziegelrot)
            }
        } else Spacer(Modifier.height(24.dp))
    }

    // großes Bild nur einmal dekodieren, nicht bei jedem Neuzeichnen
    if (gross) vorschau?.let { val voll = remember { Fotos.laden(ctx, g.id) ?: it }; FotoVollbild(voll) { gross = false } }
    if (abgabeFrage) AbgabeDialog({ o -> g = g.copy(abgegebenAm = System.currentTimeMillis(), abgabeOrt = o); abgabeFrage = false }, { abgabeFrage = false })
    if (loeschenFrage) BestaetigenDialog("Material löschen?", "„${g.titel}“ wird endgültig gelöscht.", "Löschen",
        { store.loeschen(start); loeschenFrage = false; onFertig() }, { loeschenFrage = false })
}

// MARK: Foto-Abschnitt (Feuerlöscher)

@Composable
fun FotoAbschnitt(id: String) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var fotoDa by remember { mutableStateOf(Fotos.datei(ctx, id).exists()) }
    var version by remember { mutableIntStateOf(0) }
    var vorschau by remember { mutableStateOf<Bitmap?>(null) }
    var gross by remember { mutableStateOf(false) }
    LaunchedEffect(fotoDa, version) {
        vorschau = if (fotoDa) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Fotos.laden(ctx, id, 900) } else null
    }
    fun uebernehmen(uri: Uri) {
        thread {
            val ok = Fotos.speichern(ctx, id, uri)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (ok) { fotoDa = true; version++; store.fotoGeaendert() }
            }
        }
    }
    val galerie = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(::uebernehmen) }
    var kameraUri by remember { mutableStateOf<Uri?>(null) }
    val kamera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) kameraUri?.let(::uebernehmen) }

    Abschnitt("Foto")
    vorschau?.let { b ->
        Image(b.asImageBitmap(), "Foto", contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(12.dp)).clickable { gross = true })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        OutlinedButton(onClick = { galerie.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            Icon(Icons.Filled.PhotoLibrary, null); Text(" Galerie")
        }
        OutlinedButton(onClick = {
            val ordner = File(ctx.cacheDir, "kamera").apply { mkdirs() }
            val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".dateien", File(ordner, Fotos.dateiName(id)))
            kameraUri = u
            kamera.launch(u)
        }) { Icon(Icons.Filled.PhotoCamera, null); Text(" Kamera") }
        if (fotoDa) TextButton(onClick = { Fotos.loeschen(ctx, id); fotoDa = false; store.fotoGeaendert() }) {
            Text("Entfernen", color = P.farben.ziegelrot)
        }
    }
    if (gross) vorschau?.let { val voll = remember { Fotos.laden(ctx, id) ?: it }; FotoVollbild(voll) { gross = false } }
}

// MARK: Feuerlöscher bearbeiten

@Composable
fun FeuerEditor(start: Feuerloescher, neu: Boolean, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var f by remember { mutableStateOf(start) }
    var loeschenFrage by remember { mutableStateOf(false) }
    EditorRahmen(if (neu) "Neuer Feuerlöscher" else "Feuerlöscher", onAbbrechen = {
        if (neu) { Fotos.loeschen(ctx, start.id); store.fotoGeaendert() }
        onFertig()
    }, onSichern = { store.feuerSpeichern(f); onFertig() }) {
        Abschnitt("Feuerlöscher")
        Feld("Bezeichnung (z. B. PG 6)", f.bezeichnung, { f = f.copy(bezeichnung = it) })
        Feld("Standort", f.standort, { f = f.copy(standort = it) })
        Feld("Nummer", f.nummer, { f = f.copy(nummer = it) })
        Abschnitt("Prüfung (alle 2 Jahre)")
        MonatFeld("Letzte Prüfung", f.letztePruefung) { f = f.copy(letztePruefung = it) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
            Text("Nächste Prüfung", modifier = Modifier.weight(1f))
            Text(f.naechstePruefung?.short ?: "–", fontWeight = FontWeight.SemiBold)
        }
        Text(
            Erinnerungen.beschreibung(Daten(feuerloescher = listOf(f.copy(abgegebenAm = null))).termine(null).firstOrNull()),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)
        )
        FotoAbschnitt(start.id)
        Abschnitt("Bemerkungen")
        Feld("Bemerkungen", f.bemerkung, { f = f.copy(bemerkung = it) }, mehrzeilig = true)
        if (!neu) TextButton(onClick = { loeschenFrage = true }, modifier = Modifier.padding(vertical = 16.dp)) {
            Icon(Icons.Filled.Delete, null, tint = P.farben.ziegelrot); Text(" Feuerlöscher löschen", color = P.farben.ziegelrot)
        }
    }
    if (loeschenFrage) BestaetigenDialog("Feuerlöscher löschen?", "„${f.titel}“ wird endgültig gelöscht.", "Löschen",
        { store.feuerLoeschen(start); loeschenFrage = false; onFertig() }, { loeschenFrage = false })
}

// MARK: Fahrzeug

/** Neues Fahrzeug: erst Name, dann Kennzeichen */
@Composable
fun FahrzeugNeuDialog(ort: String, onFertig: (Fahrzeug?) -> Unit) {
    var schritt by remember { mutableIntStateOf(0) }
    var name by remember { mutableStateOf("") }
    if (schritt == 0) {
        TextEingabeDialog("Neues Fahrzeug", "Name des Fahrzeugs (z. B. Wolf, Unimog)", knopf = "Weiter",
            onFertig = { name = it; schritt = 1 }, onAbbrechen = { onFertig(null) })
    } else {
        var kz by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { onFertig(null) },
            title = { Text("Kennzeichen") },
            text = {
                Column {
                    Text("Kennzeichen für „$name“ (optional)", modifier = Modifier.padding(bottom = 8.dp))
                    OutlinedTextField(kz, { kz = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                }
            },
            confirmButton = { TextButton(onClick = { onFertig(Fahrzeug(lagerort = ort, name = name, kennzeichen = kz.trim())) }) { Text("Anlegen") } },
            dismissButton = { TextButton(onClick = { onFertig(null) }) { Text("Abbrechen") } }
        )
    }
}

private val INTERVALLE = listOf(1, 3, 6, 12, 24, 36, 48, 60)

@Composable
fun IntervallWahl(wert: Int, onChange: (Int) -> Unit) {
    var offen by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { offen = true }) { Text(Frist.intervallText(wert)); Icon(Icons.Filled.ArrowDropDown, null) }
        DropdownMenu(offen, { offen = false }) {
            (INTERVALLE + wert).distinct().sorted().forEach { m ->
                DropdownMenuItem(text = { Text(Frist.intervallText(m)) }, onClick = { onChange(m); offen = false })
            }
        }
    }
}

@Composable
fun FahrzeugEditor(start: Fahrzeug, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var fz by remember { mutableStateOf(start) }
    var loeschenFrage by remember { mutableStateOf(false) }
    var standText by remember { mutableStateOf(start.stundenStand?.let { "%.0f".format(it) } ?: "") }
    EditorRahmen("Fahrzeug", sichernAktiv = fz.name.isNotBlank(), onAbbrechen = onFertig, onSichern = {
        var f = fz
        if (f.betriebsstunden) {
            val neu = stundenLesen(standText)
            if (neu != f.stundenStand) f = f.copy(stundenStand = neu, stundenDatum = neu?.let { System.currentTimeMillis() })
        }
        f = f.copy(fristen = f.fristen.map { fr ->
            val l = fr.letzteStunden; val iv = fr.stundenIntervall
            if (f.zaehltStunden(fr) && l != null && iv != null && fr.naechsteStunden == null) fr.copy(naechsteStunden = l + iv) else fr
        })
        store.fahrzeugSpeichern(f); onFertig()
    }) {
        Abschnitt("Fahrzeug")
        Feld("Name", fz.name, { fz = fz.copy(name = it) })
        Feld("Kennzeichen", fz.kennzeichen, { fz = fz.copy(kennzeichen = it) })
        Feld("Bemerkungen", fz.bemerkung, { fz = fz.copy(bemerkung = it) }, mehrzeilig = true)
        FotoAbschnitt(start.id)
        Abschnitt("Zähler")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Betriebsstunden", modifier = Modifier.weight(1f))
            Switch(fz.betriebsstunden, { fz = fz.copy(betriebsstunden = it) })
        }
        if (fz.betriebsstunden) {
            Feld("Aktueller Stand (h)", standText, { standText = it }, zahl = true)
            Feld("Vorwarnung (h vorher)", fz.stundenVorlauf.toString(), { t -> t.filter { it.isDigit() }.toIntOrNull()?.let { fz = fz.copy(stundenVorlauf = it) } }, zahl = true)
            Text("Bei jeder Frist unten wählen, ob sie nach Monaten oder nach Stunden zählt.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Abschnitt("Fristen")
        fun aendere(id: String, f: (Frist) -> Frist) { fz = fz.copy(fristen = fz.fristen.map { if (it.id == id) f(it) else it }) }
        fz.fristen.forEach { fr ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Switch(fr.aktiv, { a -> aendere(fr.id) { it.copy(aktiv = a) } })
                Text("  ${fristName(fr.id)}", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (fz.zaehltStunden(fr)) {
                    OutlinedTextField(fr.stundenIntervall?.toString() ?: "", { t -> aendere(fr.id) { it.copy(stundenIntervall = t.filter { c -> c.isDigit() }.toIntOrNull()) } },
                        singleLine = true, suffix = { Text("h") }, placeholder = { Text("250") }, modifier = Modifier.width(110.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                } else IntervallWahl(fr.intervall) { m -> aendere(fr.id) { it.copy(intervall = m) } }
            }
            if (fz.betriebsstunden && fr.aktiv) {
                Row(Modifier.fillMaxWidth().padding(start = 52.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!fr.nachStunden, { aendere(fr.id) { it.copy(nachStunden = false) } }, label = { Text("Monate") })
                    FilterChip(fr.nachStunden, { aendere(fr.id) { it.copy(nachStunden = true) } }, label = { Text("Stunden") })
                }
            }
        }
        TextButton(onClick = { loeschenFrage = true }, modifier = Modifier.padding(vertical = 16.dp)) {
            Icon(Icons.Filled.Delete, null, tint = P.farben.ziegelrot); Text(" Fahrzeug löschen", color = P.farben.ziegelrot)
        }
    }
    if (loeschenFrage) BestaetigenDialog("Fahrzeug löschen?", "„${fz.anzeigeName}“ mit allen Fristen wird gelöscht.", "Löschen",
        { store.fahrzeugLoeschen(start); loeschenFrage = false; onFertig() }, { loeschenFrage = false })
}

@Composable
fun FristEditor(fz: Fahrzeug, start: Frist, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var fr by remember { mutableStateOf(start) }
    EditorRahmen("${fristName(fr.id)} – ${fz.anzeigeName}", onAbbrechen = onFertig, onSichern = { store.fristSpeichern(fz.id, fr); onFertig() }) {
        Abschnitt("Frist")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Aktiv", modifier = Modifier.weight(1f)); Switch(fr.aktiv, { fr = fr.copy(aktiv = it) })
        }
        if (!fz.zaehltStunden(fr)) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Intervall", modifier = Modifier.weight(1f)); IntervallWahl(fr.intervall) { fr = fr.copy(intervall = it) }
        }
        if (fz.zaehltStunden(fr)) {
            Abschnitt("Betriebsstunden")
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
                Text("Aktueller Stand", modifier = Modifier.weight(1f)); Text(stundenText(fz.stundenStand), fontWeight = FontWeight.SemiBold)
            }
            var letzteText by remember { mutableStateOf(fr.letzteStunden?.let { "%.0f".format(it) } ?: "") }
            var naechsteText by remember { mutableStateOf(fr.naechsteStunden?.let { "%.0f".format(it) } ?: "") }
            var ivText by remember { mutableStateOf(fr.stundenIntervall?.toString() ?: "") }
            Feld("Intervall (h)", ivText, { t ->
                ivText = t
                val iv = t.filter { it.isDigit() }.toIntOrNull()
                val l = fr.letzteStunden
                fr = fr.copy(stundenIntervall = iv, naechsteStunden = if (l != null && iv != null) l + iv else fr.naechsteStunden)
                if (l != null && iv != null) naechsteText = "%.0f".format(l + iv)
            }, zahl = true)
            Feld("Letzte Prüfung bei (h)", letzteText, { t ->
                letzteText = t
                val l = stundenLesen(t)
                val iv = fr.stundenIntervall
                fr = fr.copy(letzteStunden = l, naechsteStunden = if (l != null && iv != null) l + iv else fr.naechsteStunden)
                if (l != null && iv != null) naechsteText = "%.0f".format(l + iv)
            }, zahl = true)
            Feld("Nächste Prüfung bei (h)", naechsteText, { t -> naechsteText = t; fr = fr.copy(naechsteStunden = stundenLesen(t)) }, zahl = true)
            TextButton(enabled = fz.stundenStand != null, onClick = {
                val s = fz.stundenStand ?: return@TextButton
                val n = fr.stundenIntervall?.let { s + it }
                fr = fr.copy(letzteStunden = s, naechsteStunden = n, eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
                letzteText = "%.0f".format(s); naechsteText = n?.let { "%.0f".format(it) } ?: ""
            }) { Icon(Icons.Filled.CheckCircle, null); Text(" Prüfung erledigt (beim aktuellen Stand)") }
            Text(restText(fr.naechsteStunden?.let { n -> fz.stundenStand?.let { n - it } }) + ". Stunden-Fristen stehen nicht im Kalender – den Stand regelmäßig beim Fahrzeug eintragen.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        } else {
        Abschnitt("Prüfung")
        MonatFeld("Letzte Prüfung", fr.letzte) { v ->
            fr = fr.copy(letzte = v, naechste = v?.adding(fr.intervall) ?: fr.naechste, eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
        }
        MonatFeld("Nächste Prüfung", fr.naechste) { fr = fr.copy(naechste = it) }
        Text(
            Erinnerungen.beschreibung(Daten(fahrzeuge = listOf(fz.copy(fristen = listOf(fr.copy(abgegebenAm = null, aktiv = true))))).termine(null).firstOrNull()),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)
        )
        }
        if (fr.eingesteuertAm != null || fr.abgegebenAm != null) {
            Abschnitt("Stand")
            fr.eingesteuertAm?.let { Text("Eingesteuert ${fmtDatum(it)}", color = P.farben.ocker) }
            fr.abgegebenAm?.let { Text("Abgegeben ${fmtDatum(it)}" + if (fr.abgabeOrt.isEmpty()) "" else " – ${fr.abgabeOrt}", color = P.farben.stahlblau) }
            Text("Wird beim Eintragen einer neuen letzten Prüfung zurückgesetzt.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

// MARK: Lagerort-Auswahl im Import

@Composable
fun OrtWahl(orte: List<String>, gewaehlt: String, neuName: String, onWahl: (String) -> Unit, onNeuName: (String) -> Unit) {
    var offen by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { offen = true }, modifier = Modifier.fillMaxWidth()) {
            Text(if (gewaehlt == NEUER_ORT) "Neuer Lagerort …" else gewaehlt.ifEmpty { "Lagerort wählen" }, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(offen, { offen = false }) {
            orte.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { onWahl(o); offen = false }) }
            DropdownMenuItem(text = { Text("Neuer Lagerort …") }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { onWahl(NEUER_ORT); offen = false })
        }
    }
    if (gewaehlt == NEUER_ORT) OutlinedTextField(neuName, onNeuName, singleLine = true, label = { Text("Name des Lagerorts") },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
}

const val NEUER_ORT = "\u0000neu"

// MARK: Sonstige Prüfung anlegen / bearbeiten

private val PRUEF_VORLAGEN = listOf("Elektroprüfung (DGUV V3)", "Sichtprüfung", "Leiterprüfung", "Druckprüfung", "Funktionsprüfung", "Kalibrierung")

@Composable
fun PruefungEditor(start: Pruefung, neu: Boolean, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var p by remember { mutableStateOf(start) }
    var loeschenFrage by remember { mutableStateOf(false) }
    var ortMenue by remember { mutableStateOf(false) }
    var artMenue by remember { mutableStateOf(false) }
    val vorschlaege = remember { store.pruefArten.let { e -> e + PRUEF_VORLAGEN.filter { it !in e } } }
    EditorRahmen(
        if (neu) "Neue Prüfung" else "Prüfung", sichernAktiv = p.bezeichnung.isNotBlank(),
        onAbbrechen = {
            if (neu) { Fotos.loeschen(ctx, start.id); store.fotoGeaendert() }
            onFertig()
        },
        onSichern = { store.pruefungSpeichern(p.copy(bezeichnung = p.bezeichnung.trim(), art = p.art.trim())); onFertig() }
    ) {
        Abschnitt("Lagerort")
        Box {
            OutlinedButton(onClick = { ortMenue = true }, modifier = Modifier.fillMaxWidth()) {
                Text(p.lagerort, modifier = Modifier.weight(1f)); Icon(Icons.Filled.ArrowDropDown, null)
            }
            DropdownMenu(ortMenue, { ortMenue = false }) {
                store.daten.lagerorte.forEach { o -> DropdownMenuItem(text = { Text(o) }, onClick = { p = p.copy(lagerort = o); ortMenue = false }) }
            }
        }
        Abschnitt("Was wird geprüft?")
        Feld("Material, z. B. Kabeltrommel 50 m", p.bezeichnung, { p = p.copy(bezeichnung = it) })
        Box {
            OutlinedTextField(p.art, { p = p.copy(art = it) }, label = { Text("Art der Prüfung") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                trailingIcon = { IconButton(onClick = { artMenue = true }) { Icon(Icons.Filled.ArrowDropDown, "Prüfart auswählen") } })
            DropdownMenu(artMenue, { artMenue = false }) {
                vorschlaege.forEach { v -> DropdownMenuItem(text = { Text(v) }, onClick = { p = p.copy(art = v); artMenue = false }) }
            }
        }
        Abschnitt("Zeitraum")
        MonatFeld("Letzte Prüfung", p.letztePruefung) { v -> p = p.copy(letztePruefung = v, naechstePruefung = v?.adding(p.intervall) ?: p.naechstePruefung) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text("Gültig", modifier = Modifier.weight(1f))
            IconButton(onClick = { if (p.intervall > 1) { val iv = p.intervall - 1; p = p.copy(intervall = iv, naechstePruefung = p.letztePruefung?.adding(iv) ?: p.naechstePruefung) } }) {
                Icon(Icons.Filled.Remove, "weniger")
            }
            Text("${p.intervall} Monat${if (p.intervall == 1) "" else "e"}", fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { if (p.intervall < 120) { val iv = p.intervall + 1; p = p.copy(intervall = iv, naechstePruefung = p.letztePruefung?.adding(iv) ?: p.naechstePruefung) } }) {
                Icon(Icons.Filled.Add, "mehr")
            }
        }
        MonatFeld("Nächste Prüfung", p.naechstePruefung) { p = p.copy(naechstePruefung = it) }
        TextButton(onClick = {
            p = p.copy(letztePruefung = YM.now(), naechstePruefung = YM.now().adding(p.intervall), eingesteuertAm = null, abgegebenAm = null, abgabeOrt = "")
        }) { Icon(Icons.Filled.CheckCircle, null); Text(" Prüfung erledigt (diesen Monat)") }
        Text("„Nächste Prüfung“ wird aus letzter Prüfung + Gültigkeit berechnet. Erinnerungen wie unter Einstellungen → Erinnerungen eingestellt.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        FotoAbschnitt(start.id)
        Abschnitt("Bemerkungen")
        Feld("Bemerkungen", p.bemerkung, { p = p.copy(bemerkung = it) }, mehrzeilig = true)
        if (!neu) TextButton(onClick = { loeschenFrage = true }, modifier = Modifier.padding(vertical = 16.dp)) {
            Icon(Icons.Filled.Delete, null, tint = P.farben.ziegelrot); Text(" Prüfung löschen", color = P.farben.ziegelrot)
        }
    }
    if (loeschenFrage) BestaetigenDialog("Prüfung löschen?", "„${p.titel}“ wird endgültig gelöscht.", "Löschen",
        { store.pruefungLoeschen(start); loeschenFrage = false; onFertig() }, { loeschenFrage = false })
}

// MARK: Einstellungen → Erinnerungen (bis zu 3, Tag, Uhrzeit)

@Composable
fun ErinnerungDialog(onFertig: () -> Unit) {
    val ctx = LocalContext.current
    var e by remember { mutableStateOf(Erinnerungen.einstellung) }
    val optionen = listOf(-1, 0, 1, 2, 3, 6)
    fun name(v: Int) = when (v) { -1 -> "Aus"; 0 -> "Im Fälligkeitsmonat"; 1 -> "1 Monat vorher"; else -> "$v Monate vorher" }
    SpaltenDialog(
        onDismissRequest = onFertig,
        title = { Text("Erinnerungen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (0..2).forEach { i ->
                    var offen by remember { mutableStateOf(false) }
                    Text("${i + 1}. Erinnerung", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Box {
                        OutlinedButton(onClick = { offen = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(name(e.vor[i]), modifier = Modifier.weight(1f)); Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(offen, { offen = false }) {
                            optionen.forEach { o ->
                                DropdownMenuItem(text = { Text(name(o)) }, onClick = {
                                    e = e.copy(vor = e.vor.toMutableList().also { it[i] = o }); offen = false
                                })
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Am ${e.tag}. des Monats", modifier = Modifier.weight(1f))
                    IconButton(onClick = { if (e.tag > 1) e = e.copy(tag = e.tag - 1) }) { Icon(Icons.Filled.Remove, "früher") }
                    IconButton(onClick = { if (e.tag < 28) e = e.copy(tag = e.tag + 1) }) { Icon(Icons.Filled.Add, "später") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Uhrzeit ${e.uhrzeit}", modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        android.app.TimePickerDialog(ctx, { _, h, m -> e = e.copy(stunde = h, minute = m) }, e.stunde, e.minute, true).show()
                    }) { Text("Ändern") }
                }
                Text("Gilt für alle Bereiche, nur auf diesem Gerät. Monatliche Fristen (F1) erinnern nur im Fälligkeitsmonat.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { Erinnerungen.speichern(ctx, e); onFertig() }) { Text("Sichern") } },
        dismissButton = { TextButton(onClick = onFertig) { Text("Abbrechen") } }
    )
}

// MARK: Exportieren – erst Lagerort, dann Inhalt, dann Format

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportDialog(startOrt: String, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val d = store.daten
    var ort by remember { mutableStateOf(startOrt) }
    var inhalt by remember { mutableStateOf(0) }
    var format by remember { mutableStateOf(0) }   // 0 Excel · 1 PDF · 2 CSV
    val inhalte = listOf("Kal-Mat", "Feuerlöscher", "Sonstige Prüfungen", "Fahrzeuge", "Prüfplan", "Standorte")
    val formate = listOf("Excel", "PDF", "CSV")

    fun tabelle(): ExportTabelle {
        val name = ort.ifEmpty { "Alle Lagerorte" }
        fun imOrt(o: String) = ort.isEmpty() || o == ort
        return when (inhalt) {
            0 -> Export.kalmat(name, d.geraete.filter { imOrt(it.lagerort) })
            1 -> Export.feuer(name, d.feuerloescher.filter { imOrt(it.lagerort) })
            2 -> Export.pruefungen(name, d.pruefungen.filter { imOrt(it.lagerort) })
            3 -> Export.fahrzeuge("$name – Fahrzeuge", d.fahrzeuge.filter { imOrt(it.lagerort) })
            4 -> Export.plan("$name - Prüfplan", d.termine(ort.ifEmpty { null }))
            else -> Export.standorte(name, d.fahrzeuge.filter { imOrt(it.lagerort) })
        }
    }

    @Composable
    fun Wahl(text: String, an: Boolean, klick: () -> Unit) {
        Row(Modifier.fillMaxWidth().clickable(onClick = klick).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(an, klick)
            Text(text)
        }
    }

    SpaltenDialog(
        onDismissRequest = onFertig,
        title = { Text("Exportieren") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Lagerort", style = MaterialTheme.typography.labelLarge)
                Wahl("Alle Lagerorte", ort.isEmpty()) { ort = "" }
                d.lagerorte.forEach { o -> Wahl(o, ort == o) { ort = o } }
                Text("Inhalt", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                inhalte.forEachIndexed { i, t -> Wahl(t, inhalt == i) { inhalt = i } }
                Text("Format", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    formate.forEachIndexed { i, t -> FilterChip(format == i, { format = i }, label = { Text(t) }) }
                }
                Text(
                    when (format) {
                        0 -> "Excel-Datei (.xlsx): Kopfzeile fixiert, mit Filter, überfällig rosa, abgegeben gelb, Querformat auf eine Seitenbreite."
                        1 -> "PDF im Querformat, wie die bisherige Liste."
                        else -> "CSV mit Semikolon – für den Import in andere Programme."
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val t = tabelle()
                val f = format
                onFertig()
                kotlin.concurrent.thread {
                    try {
                        val datei = when (f) {
                            0 -> Export.xlsx(ctx, t)
                            1 -> Export.pdf(ctx, t)
                            else -> Export.csv(ctx, t)
                        }
                        android.os.Handler(android.os.Looper.getMainLooper()).post { Export.teilen(ctx, datei) }
                    } catch (e: Exception) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post { a.meldung("Export fehlgeschlagen") }
                    }
                }
            }) { Text("Exportieren", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onFertig) { Text("Abbrechen") } }
    )
}

// MARK: Einstellungen → Sicherheit (App-Sperre)

@Composable
fun SperreDialog(onFertig: () -> Unit) {
    val ctx = LocalContext.current
    var an by remember { mutableStateOf(Sperre.an(ctx)) }
    var minuten by remember { mutableStateOf(Sperre.minuten(ctx)) }
    val gesichert = remember { Sperre.geraetGesichert(ctx) }
    val stufen = listOf(0 to "Sofort", 1 to "Nach 1 Minute", 5 to "Nach 5 Minuten", 15 to "Nach 15 Minuten")
    SpaltenDialog(
        onDismissRequest = onFertig,
        title = { Text("App-Sperre") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().clickable { an = !an }, verticalAlignment = Alignment.CenterVertically) {
                    Text("Mit Fingerabdruck / PIN schützen", modifier = Modifier.weight(1f))
                    Switch(an, { an = it })
                }
                if (an) {
                    Text("Sperren, wenn die App im Hintergrund war:", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
                    stufen.forEach { (m, t) ->
                        Row(Modifier.fillMaxWidth().clickable { minuten = m }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(minuten == m, { minuten = m })
                            Text(t)
                        }
                    }
                }
                Text(
                    if (gesichert) "Entsperrt wird mit Fingerabdruck, Gesicht oder der PIN/dem Muster dieses Geräts. Beim Öffnen der App wird immer gefragt. Gilt nur für dieses Gerät."
                    else "Auf diesem Gerät ist keine Bildschirmsperre eingerichtet – die App-Sperre greift erst, wenn du in den Android-Einstellungen eine PIN, ein Muster oder ein Passwort festlegst.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (gesichert) MaterialTheme.colorScheme.onSurfaceVariant else P.farben.ziegelrot,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        },
        confirmButton = { TextButton(onClick = { Sperre.setzen(ctx, an, minuten); onFertig() }) { Text("Sichern") } },
        dismissButton = { TextButton(onClick = onFertig) { Text("Abbrechen") } }
    )
}
