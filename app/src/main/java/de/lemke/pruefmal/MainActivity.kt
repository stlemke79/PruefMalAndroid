package de.lemke.pruefmal

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Einplanen darf den Start nie verhindern
        try { Erinnerungen.einplanen(this) } catch (e: Exception) { android.util.Log.e("PruefMal", "Erinnerungen einplanen", e) }
        try { Backup.einplanen(this) } catch (e: Exception) { android.util.Log.e("PruefMal", "Backup einplanen", e) }
        Sperre.einrichten(this)
        // gesperrt: App-Inhalt (inkl. offener Dialoge) wird nicht gezeigt
        setContent {
            if (Sperre.gesperrt) {
                val d = getSharedPreferences("ui", MODE_PRIVATE).getString("darstellung", "system") ?: "system"
                PruefMalTheme(d) { SperrAnsicht { Sperre.entsperren(this) } }
            } else App()
        }
    }

    override fun onStart() {
        super.onStart()
        Sperre.imVordergrund(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) Sperre.inHintergrund()
    }

    override fun onResume() {
        super.onResume()
        Store.get(this).abgleichen()
        val app = applicationContext
        imHintergrund {
            try { Erinnerungen.jetztPruefen(app) } catch (e: Exception) { android.util.Log.e("PruefMal", "Erinnerungen", e) }
            Backup.pruefen(app)          // Monats-Backup fällig? (ggf. nachholen)
        }
    }
}

private val haupt = Handler(Looper.getMainLooper())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val ui = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var darstellung by remember { mutableStateOf(ui.getString("darstellung", "system") ?: "system") }

    PruefMalTheme(darstellung) {
        val d = store.daten
        val a = remember { Aktionen(store) }
        var ort by rememberSaveable { mutableStateOf(ui.getString("lagerFilter", "") ?: "") }   // "" = alle
        if (ort.isNotEmpty() && ort !in d.lagerorte) ort = ""
        LaunchedEffect(ort) { ui.edit().putString("lagerFilter", ort).apply() }
        var tab by rememberSaveable { mutableIntStateOf(ui.getInt("tab", 0)) }
        LaunchedEffect(tab) { ui.edit().putInt("tab", tab).apply() }
        var seite by rememberSaveable { mutableStateOf(ui.getString("seite", "uebersicht") ?: "uebersicht") }
        LaunchedEffect(seite) { ui.edit().putString("seite", seite).apply() }
        var importPaket by remember { mutableStateOf<Import.Paket?>(null) }
        var meldung by remember { mutableStateOf<String?>(null) }

        // Benachrichtigungen erlauben (Android 13+)
        val benachrichtigung = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33 && !Erinnerungen.darf(ctx)) benachrichtigung.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val importWahl = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) imHintergrund {
                val e = try { Import.lesen(ctx, uri) } catch (ex: Exception) { Import.Ergebnis.Fehler("Datei konnte nicht gelesen werden.") }
                haupt.post {
                    when (e) {
                        is Import.Ergebnis.Ok -> importPaket = e.paket
                        is Import.Ergebnis.Fehler -> meldung = e.text
                    }
                }
            }
        }
        androidx.activity.compose.BackHandler(a.fahrzeugOffen != null) { a.fahrzeugOffen = null }

        CompositionLocalProvider(LokaleAktionen provides a) {
            BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                val breit = maxWidth >= 840.dp
                val einstellungen = @Composable {
                    EinstellungenSeite(ort, { importWahl.launch(arrayOf("*/*")) }, darstellung) {
                        darstellung = it; ui.edit().putString("darstellung", it).apply()
                    }
                }
                when {
                    d.lagerorte.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Filled.Verified, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
                        Text("Willkommen bei PrüfMal", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
                        Text("Lege zuerst einen Lagerort an (z. B. ELKO) oder importiere eine Liste.", textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
                        Button(onClick = { a.neuerOrt = true }) { Icon(Icons.Filled.Add, null); Text(" Lagerort anlegen") }
                        OutlinedButton(onClick = { importWahl.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 8.dp)) { Text("Liste importieren") }
                    }
                    breit -> TabletAnsicht(ort, { ort = it }, seite, { seite = it; a.fahrzeugOffen = null }, einstellungen)
                    else -> Box(Modifier.fillMaxSize().statusBarsPadding()) {
                        val offen = a.fahrzeugOffen
                        when {
                            offen != null && tab != 3 -> FahrzeugSeite(offen) { a.fahrzeugOffen = null }
                            tab == 0 -> UebersichtSeite(ort, { ort = it }, fabUnten = 96.dp)
                            tab == 1 -> BestandSeite(ort, { ort = it })
                            tab == 2 -> StandorteAnsicht(ort, mitAuswahl = false, kopf = {
                                Column {
                                    GrosserTitel("Standorte")
                                    Box(Modifier.padding(vertical = 8.dp)) { LagerChips(ort, d.lagerorte) { ort = it } }
                                }
                            }) { fz -> a.fahrzeugOffen = fz.id }
                            else -> einstellungen()
                        }
                        val ueberfaellig = remember(d) { d.uebersicht(null).count { it.status == Status.UEBERFAELLIG } }
                        TabLeiste(tab, ueberfaellig,
                            Modifier.align(Alignment.BottomCenter)) { tab = it; a.fahrzeugOffen = null }
                    }
                }
                ToastAnzeige(a.toast, Modifier.align(Alignment.BottomCenter).padding(bottom = 110.dp))
            }

            // MARK: Dialoge (einmal an der Wurzel)
            // Tablet/Foldable (≥ 840 dp): Editoren stehen rechts in der Spalte (TabletAnsicht), sonst Vollbild-Dialog
            val grossesLayout = LocalConfiguration.current.screenWidthDp >= 840 && d.lagerorte.isNotEmpty()
            if (!grossesLayout) EditorSpalte()
            a.pruefungAbgabe?.let { p -> AbgabeDialog({ o -> a.pruefungAbgabeSichern(p, o); a.pruefungAbgabe = null }, { a.pruefungAbgabe = null }) }
            a.loeschenPruefung?.let { p ->
                BestaetigenDialog("Prüfung löschen?", "„${p.titel}“ wird endgültig gelöscht.", "Löschen",
                    { store.pruefungLoeschen(p); a.loeschenPruefung = null }, { a.loeschenPruefung = null })
            }
            a.fristAbgabe?.let { e ->
                val v = d.fahrzeuge.firstOrNull { it.id == e.first.id } ?: e.first
                FahrzeugAbgabeDialog(v, e.second) { a.fristAbgabe = null }
            }
            a.fristenBogen?.let { z -> key(z.fahrzeug.id + z.modus) { FristenBogenDialog(z) { a.fristenBogen = null } } }
            a.kalAbgabe?.let { g -> AbgabeDialog({ o -> a.kalAbgeben(g, o); a.kalAbgabe = null }, { a.kalAbgabe = null }) }
            a.feuerAbgabe?.let { f -> AbgabeDialog({ o -> a.feuerAbgabeSichern(f, o); a.feuerAbgabe = null }, { a.feuerAbgabe = null }) }
            a.neuesFahrzeugOrt?.let { o ->
                FahrzeugNeuDialog(o) { fz ->
                    a.neuesFahrzeugOrt = null
                    if (fz != null) { store.fahrzeugSpeichern(fz); a.fahrzeugOffen = fz.id; a.meldung("Angelegt: ${fz.name} ($o)") }
                }
            }
            if (a.neuerOrt) TextEingabeDialog("Neuer Lagerort", "Name des Lagerorts (z. B. ELKO)", knopf = "Anlegen",
                onFertig = { n ->
                    if (store.ortAnlegen(n)) a.meldung("Lagerort ${n.trim()} angelegt") else meldung = "Lagerort „$n“ gibt es schon."
                    a.neuerOrt = false
                }, onAbbrechen = { a.neuerOrt = false })
            a.loeschenGeraet?.let { g ->
                BestaetigenDialog("Material löschen?", "„${g.titel}“ wird endgültig gelöscht.", "Löschen",
                    { store.loeschen(g); a.loeschenGeraet = null }, { a.loeschenGeraet = null })
            }
            a.loeschenFeuer?.let { f ->
                BestaetigenDialog("Feuerlöscher löschen?", "„${f.titel}“ wird endgültig gelöscht.", "Löschen",
                    { store.feuerLoeschen(f); Fotos.loeschen(ctx, f.id); store.fotoGeaendert(); a.loeschenFeuer = null }, { a.loeschenFeuer = null })
            }
            a.loeschenFahrzeug?.let { v ->
                BestaetigenDialog("Fahrzeug löschen?", "„${v.anzeigeName}“ mit allen Fristen wird gelöscht.", "Löschen",
                    { store.fahrzeugLoeschen(v); a.loeschenFahrzeug = null; a.fahrzeugOffen = null }, { a.loeschenFahrzeug = null })
            }
            a.fotoGross?.let { FotoVollbild(it) { a.fotoGross = null } }
            a.stundenFahrzeug?.let { v ->
                var text by remember(v.id) { mutableStateOf(v.stundenStand?.let { "%.0f".format(it) } ?: "") }
                AlertDialog(
                    onDismissRequest = { a.stundenFahrzeug = null },
                    title = { Text("Stundenzähler „${v.name}“") },
                    text = {
                        Column {
                            Text("Aktuellen Stand des Betriebsstundenzählers eingeben.", modifier = Modifier.padding(bottom = 8.dp))
                            OutlinedTextField(text, { text = it }, singleLine = true, suffix = { Text("h") }, modifier = Modifier.fillMaxWidth(),
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                        }
                    },
                    confirmButton = {
                        TextButton(enabled = stundenLesen(text) != null, onClick = {
                            stundenLesen(text)?.let { a.standSichern(v, it) }
                            a.stundenFahrzeug = null
                        }) { Text("Sichern") }
                    },
                    dismissButton = { TextButton(onClick = { a.stundenFahrzeug = null }) { Text("Abbrechen") } }
                )
            }
            importPaket?.let { p ->
                ImportDialog(p, ort.ifEmpty { d.lagerorte.firstOrNull() ?: "" }, onFertig = { ziel, info ->
                    importPaket = null
                    if (ziel != null) { ort = ziel; a.meldung(info) }
                })
            }
            store.speicherFehler?.let { m ->
                AlertDialog(onDismissRequest = { store.speicherFehler = null }, title = { Text("Nicht gespeichert") }, text = { Text(m) },
                    confirmButton = { TextButton(onClick = { store.erneutSpeichern() }) { Text("Erneut versuchen") } },
                    dismissButton = { TextButton(onClick = { store.speicherFehler = null }) { Text("Später") } })
            }
            meldung?.let { m ->
                AlertDialog(onDismissRequest = { meldung = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { meldung = null }) { Text("OK") } })
            }
        }
    }
}

/** Der gerade offene Editor (Kal-Mat, Feuerlöscher, Prüfung, Fahrzeug, Frist) */
@Composable
private fun EditorSpalte() {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val d = store.daten
    a.geraetEdit?.let { e -> key(e.first.id) { GeraetEditor(e.first, e.second) { a.geraetEdit = null } } }
    a.feuerEdit?.let { e -> key(e.first.id) { FeuerEditor(e.first, e.second) { a.feuerEdit = null } } }
    a.pruefungEdit?.let { e -> key(e.first.id) { PruefungEditor(e.first, e.second) { a.pruefungEdit = null } } }
    a.fahrzeugEdit?.let { v -> key(v.id) { FahrzeugEditor(v) { a.fahrzeugEdit = null } } }
    a.fristEdit?.let { e ->
        val v = d.fahrzeuge.firstOrNull { it.id == e.first.id } ?: e.first
        key(v.id + e.second.id) { FristEditor(v, e.second) { a.fristEdit = null } }
    }
}

/** Untere Navigationsleiste nach Material 3 (Android: Beschriftung immer sichtbar) */
@Composable
private fun TabLeiste(tab: Int, ueberfaellig: Int, modifier: Modifier, onWahl: (Int) -> Unit) {
    val eintraege = listOf(
        Triple("Übersicht", Symbole.uebersicht, 0), Triple("Bestand", Symbole.bestand, 1),
        Triple("Standorte", Symbole.standorte, 2), Triple("Einstellungen", Symbole.einstellungen, 3)
    )
    NavigationBar(modifier.fillMaxWidth(), containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        eintraege.forEach { (t, icon, i) ->
            NavigationBarItem(
                selected = tab == i,
                onClick = { onWahl(i) },
                icon = {
                    BadgedBox(badge = {
                        if (i == 0 && ueberfaellig > 0) Badge(containerColor = P.farben.ziegelrot, contentColor = Color.White) { Text("$ueberfaellig") }
                    }) { Icon(icon, null) }
                },
                label = { Text(t, maxLines = 1) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = P.farben.akzent, selectedTextColor = P.farben.akzent,
                    indicatorColor = P.farben.akzent.copy(alpha = 0.16f),
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}

/** Tablet: Seitenleiste · Liste · Fahrzeug-Details */
@Composable
private fun TabletAnsicht(ort: String, onOrt: (String) -> Unit, seite: String, onSeite: (String) -> Unit, einstellungen: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val d = store.daten
    val o = ort.ifEmpty { null }
    val seiten = listOf(
        Triple("uebersicht", "Übersicht", Symbole.uebersicht), Triple("kalmat", "Kal-Mat", Symbole.kalmat),
        Triple("fahrzeuge", "Fahrzeuge", Symbole.fahrzeug), Triple("feuer", "Feuerlöscher", Symbole.feuer),
        Triple("pruefungen", "Sonstige Prüfungen", Symbole.pruefung),
        Triple("standorte", "Standorte", Symbole.standorte), Triple("einstellungen", "Einstellungen", Symbole.einstellungen)
    )
    fun badge(s: String) = when (s) {
        "uebersicht" -> d.uebersicht(null).count { it.status == Status.UEBERFAELLIG }
        "kalmat" -> d.geraete.count { (o == null || it.lagerort == o) && it.istFaellig }
        "fahrzeuge" -> d.fahrzeuge.filter { o == null || it.lagerort == o }.sumOf { it.faelligAnzahl }
        "feuer" -> d.feuerloescher.count { (o == null || it.lagerort == o) && it.istFaellig }
        "pruefungen" -> d.pruefungen.count { (o == null || it.lagerort == o) && it.istFaellig }
        else -> 0
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
    // Faltgeräte / kleine Tablets: unter 1100 dp keine dritte Spalte – Detail ersetzt dann die Liste
    val dreiSpalten = maxWidth >= 1100.dp
    val leiste = if (maxWidth >= 1000.dp) 270.dp else 230.dp
    val niedrig = maxHeight < 500.dp
    Row(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.width(leiste).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface)
                .border(1.dp, P.farben.rand, RoundedCornerShape(26.dp))
                .verticalScroll(rememberScrollState())   // niedrige Fenster (Handy quer): Seitenleiste scrollbar
                .padding(horizontal = 14.dp, vertical = if (niedrig) 14.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (niedrig) 8.dp else 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(P.farben.akzent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, null, tint = P.farben.aufAkzent)
                }
                Text("  PrüfMal", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                seiten.forEach { (k, t, icon) ->
                    val an = k == seite
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (an) P.farben.akzent else Color.Transparent).clickable { onSeite(k) }.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val f = if (an) P.farben.aufAkzent else MaterialTheme.colorScheme.onSurface
                        Icon(icon, null, tint = f, modifier = Modifier.size(22.dp))
                        Text("  $t", color = f, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        val n = badge(k)
                        if (n > 0) Box(Modifier.clip(RoundedCornerShape(11.dp)).background(if (an) P.farben.aufAkzent else P.farben.ziegelrot).padding(horizontal = 7.dp, vertical = 2.dp)) {
                            Text("$n", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (an) P.farben.akzent else Color.White)
                        }
                    }
                }
            }
        }
        val offen = a.fahrzeugOffen
        val editor = a.geraetEdit != null || a.feuerEdit != null || a.pruefungEdit != null || a.fahrzeugEdit != null || a.fristEdit != null
        val karteRechts = seite == "standorte" && offen == null && !editor && dreiSpalten
        val nurDetail = (offen != null || editor) && !dreiSpalten
        if (!nurDetail) Box(if (offen != null || editor || karteRechts) Modifier.width(440.dp).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight()) {
            when (seite) {
                "kalmat" -> BestandSeite(ort, onOrt, Bereich.KALMAT)
                "fahrzeuge" -> BestandSeite(ort, onOrt, Bereich.FAHRZEUGE)
                "feuer" -> BestandSeite(ort, onOrt, Bereich.FEUER)
                "pruefungen" -> BestandSeite(ort, onOrt, Bereich.PRUEFUNGEN)
                "standorte" -> StandorteAnsicht(ort, mitAuswahl = false, kopf = { OrtTitel(ort, d.lagerorte, "Standorte", onOrt) }, karteZeigen = !dreiSpalten,
                    antippen = { fz -> a.fahrzeugOffen = null; a.kartenFokus = fz.id + "|" + System.nanoTime() }) { fz -> a.fahrzeugOffen = fz.id }
                "einstellungen" -> einstellungen()
                else -> UebersichtSeite(ort, onOrt)
            }
        }
        if (editor) {
            // Bearbeiten rechts in der Spalte statt als Vollbild-Dialog (Liste bleibt sichtbar)
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.background)) {
                CompositionLocalProvider(LokaleSpalte provides true) { EditorSpalte() }
            }
        } else if (offen != null) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface)) {
                FahrzeugSeite(offen) { a.fahrzeugOffen = null }
            }
        } else if (karteRechts) {
            val pins = d.fahrzeuge.filter { (o == null || it.lagerort == o) && !it.standort.amLagerort && it.standort.hatKoordinaten }
            Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center) {
                if (pins.isEmpty()) Text("Kein Fahrzeug unterwegs – alle stehen am Lagerort.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else StandortKarte(pins, a.kartenFokus, Modifier.fillMaxSize())
            }
        }
    }
    }
}

// MARK: Einstellungen

@Composable
private fun EinstellungenSeite(ort: String, onImport: () -> Unit, darstellung: String, onDarstellung: (String) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val a = LokaleAktionen.current
    val ui = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    val d = store.daten
    var syncOffen by remember { mutableStateOf(false) }
    var backupOffen by remember { mutableStateOf(false) }
    var kalenderOffen by remember { mutableStateOf(false) }
    var erinnerungOffen by remember { mutableStateOf(false) }
    var sperreOffen by remember { mutableStateOf(false) }
    var fzExport by remember { mutableStateOf(false) }
    var exportMenue by remember { mutableStateOf(false) }
    var ortLoeschen by remember { mutableStateOf<String?>(null) }
    var empfaenger by remember { mutableStateOf(ui.getString("zugfuehrerMail", "") ?: "") }
    val ortName = ort.ifEmpty { "Alle Lagerorte" }
    fun imOrt(o: String) = ort.isEmpty() || o == ort
    fun teilen(t: ExportTabelle, pdf: Boolean) = imHintergrund {
        try {
            val f = if (pdf) Export.pdf(ctx, t) else Export.csv(ctx, t)
            haupt.post { Export.teilen(ctx, f) }
        } catch (e: Exception) { haupt.post { a.meldung("Export fehlgeschlagen") } }
    }
    val version = remember { try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" } }
    // Ordnername per ContentResolver nur neu holen, wenn der Abgleich-Dialog auf/zu geht (nicht bei jedem Neuzeichnen)
    val syncWert = remember(syncOffen) { if (Sync.aktiv(ctx)) Sync.ordnerName(ctx) ?: "gewählt" else "aus" }

    @Composable
    fun Gruppe(titel: String, inhalt: @Composable ColumnScope.() -> Unit) {
        GruppenTitel(titel)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface), content = inhalt)
        Spacer(Modifier.height(10.dp))
    }

    @Composable
    fun Zeile(titel: String, wert: String = "", rot: Boolean = false, trenner: Boolean = true, onClick: (() -> Unit)? = null) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Titel nie umbrechen; ein langer Wert wird rechts gekürzt
                Text(titel, fontSize = 16.sp, color = if (rot) P.farben.ziegelrot else MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(12.dp))
                Text(wert, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
                if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (trenner) HorizontalDivider(color = P.farben.rand, modifier = Modifier.padding(start = 14.dp))
        }
    }

    // Tablet/Foldable: Unterseiten (Abgleich, Backup …) rechts neben der Liste statt als Dialog
    val breit = LocalConfiguration.current.screenWidthDp >= 840
    val unterseiteOffen = syncOffen || backupOffen || erinnerungOffen || sperreOffen || exportMenue || kalenderOffen || fzExport
    fun alleZu() { syncOffen = false; backupOffen = false; erinnerungOffen = false; sperreOffen = false; exportMenue = false; kalenderOffen = false; fzExport = false }
    val unterseiten = @Composable {
        if (syncOffen) SyncDialog { syncOffen = false }
        if (backupOffen) BackupDialog { backupOffen = false }
        if (erinnerungOffen) ErinnerungDialog { erinnerungOffen = false }
        if (sperreOffen) SperreDialog { sperreOffen = false }
        if (exportMenue) ExportDialog(ort) { exportMenue = false }
        if (kalenderOffen) KalenderDialog(ort.ifEmpty { d.lagerorte.firstOrNull() ?: "" }) { kalenderOffen = false }
        if (fzExport) FahrzeugExportDialog(ort.ifEmpty { d.lagerorte.firstOrNull() ?: "" }) { tab, pdf ->
            fzExport = false
            if (tab != null) teilen(tab, pdf)
        }
    }
    Row(Modifier.fillMaxSize()) {
    Column((if (breit && unterseiteOffen) Modifier.width(440.dp) else Modifier.weight(1f)).fillMaxHeight()
        .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 120.dp)) {
        GrosserTitel("Einstellungen")
        Gruppe("Lagerorte") {
            d.lagerorte.forEach { o ->
                val n = d.anzahlFaellig(o)
                Zeile(o, if (n > 0) "$n fällig" else "", onClick = { if (store.ortIstLeer(o)) ortLoeschen = o else a.meldung("„$o“ enthält noch Einträge") })
            }
            Zeile("Neuer Lagerort …", trenner = false) { a.neuerOrt = true }
        }
        Gruppe("Daten") {
            Zeile("Abgleich-Ordner", syncWert) { alleZu(); syncOffen = true }
            Zeile("Backup", "") { alleZu(); backupOffen = true }
            Zeile("Importieren", "CSV, Excel, PDF", onClick = onImport)
            if (store.letzterImportAnzahl > 0) Zeile("Letzten Import rückgängig (${store.letzterImportAnzahl})", rot = true) {
                store.importRueckgaengig(); a.meldung("Letzter Import wurde entfernt")
            }
            Zeile("Exportieren", "Excel, PDF, CSV") { alleZu(); exportMenue = true }
            Zeile("Termine für Outlook", ".ics") {
                imHintergrund { val f = Export.ics(ctx, d.termine(null)); haupt.post { Export.teilen(ctx, f) } }
            }
            Zeile("Fahrzeuge exportieren", trenner = false) { alleZu(); fzExport = true }
        }
        Gruppe("Sicherheit") {
            Zeile("App-Sperre", Sperre.zusammenfassung(ctx), trenner = false) { alleZu(); sperreOffen = true }
        }
        Gruppe("Erinnerungen") {
            Zeile("Wann erinnern", Erinnerungen.einstellung.zusammenfassung) { alleZu(); erinnerungOffen = true }
            Zeile("Mitteilungen", if (Erinnerungen.darf(ctx)) "erlaubt" else "aus – erlauben") {
                val i = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                try { ctx.startActivity(i) } catch (_: Exception) {}
            }
            Zeile("Kalender", if (Kalender.aktiv(ctx)) "an" else "aus", trenner = false) { alleZu(); kalenderOffen = true }
        }
        Gruppe("Fristen") {
            Zeile("F-Fristen", "F5 → F4 … F1")
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text("Zugführer (E-Mail)", fontSize = 16.sp)
                OutlinedTextField(empfaenger, { empfaenger = it; ui.edit().putString("zugfuehrerMail", it.trim()).apply() },
                    placeholder = { Text("name@…, …") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email))
            }
        }
        Gruppe("Darstellung") {
            Row(Modifier.fillMaxWidth().padding(10.dp).clip(RoundedCornerShape(10.dp)).background(P.farben.fuellung).padding(2.dp)) {
                listOf("system" to "System", "hell" to "Hell", "dunkel" to "Dunkel").forEach { (k, t) ->
                    val an = k == darstellung
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (an) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .clickable { onDarstellung(k) }.heightIn(min = 36.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(t, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
        Text("PrüfMal $version", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }

    if (breit && unterseiteOffen) {
        Box(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp, top = 8.dp, bottom = 8.dp)
            .clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surface)) {
            CompositionLocalProvider(LokaleSpalte provides true) { unterseiten() }
        }
    }
    }
    if (!breit) unterseiten()
    ortLoeschen?.let { o ->
        BestaetigenDialog("Lagerort löschen?", "„$o“ wird entfernt.", "Löschen", { store.ortLoeschen(o); ortLoeschen = null }, { ortLoeschen = null })
    }
}

// MARK: Import

@Composable
private fun ImportDialog(p: Import.Paket, aktuellerOrt: String, onFertig: (String?, String) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val orte = store.daten.lagerorte
    val vorschlag = p.vorschlagOrt?.takeIf { it.isNotBlank() }
    var wahl by remember {
        mutableStateOf(
            when {
                vorschlag != null && orte.any { it.equals(vorschlag, true) } -> orte.first { it.equals(vorschlag, true) }
                vorschlag != null -> NEUER_ORT
                aktuellerOrt.isNotEmpty() -> aktuellerOrt
                else -> NEUER_ORT
            }
        )
    }
    var neuName by remember { mutableStateOf(vorschlag ?: "") }
    val ziel = if (wahl == NEUER_ORT) neuName.trim() else wahl

    val inhalt = when {
        p.fahrzeug != null -> "Fahrzeug „${p.fahrzeug.anzeigeName}“ mit ${p.fahrzeug.fristen.count { it.aktiv }} Fristen"
        p.istFeuer -> "${p.feuer.size} Feuerlöscher"
        else -> "${p.geraete.size} Kal-Mat-Einträge"
    }
    val beispiele = when {
        p.fahrzeug != null -> p.fahrzeug.fristen.filter { it.aktiv }.map { "${it.id}: nächste ${it.naechste?.short ?: "–"}" }
        p.istFeuer -> p.feuer.map { "${it.titel} – ${it.standort} – ${it.letztePruefung?.short ?: "–"}" }
        else -> p.geraete.map { "${it.titel} – ${it.versorgNr} – ${it.naechstePruefung?.short ?: "–"}" }
    }

    AlertDialog(
        onDismissRequest = { onFertig(null, "") },
        title = { Text("Importieren") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("„${p.dateiname}“", fontWeight = FontWeight.SemiBold)
                Text(inhalt, modifier = Modifier.padding(vertical = 4.dp))
                beispiele.take(6).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (beispiele.size > 6) Text("… und ${beispiele.size - 6} weitere", style = MaterialTheme.typography.bodySmall)
                Text("In Lagerort", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                OrtWahl(orte, wahl, neuName, { wahl = it }, { neuName = it })
                Text("Bitte nach dem Import kurz prüfen – fehlende Angaben kannst du von Hand nachtragen.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = ziel.isNotEmpty(), onClick = {
                val d = store.daten
                // Doppelte (gleiche MatNr + SN + Equipment im Lagerort) überspringen
                val vorhanden = d.geraete.filter { it.lagerort == ziel }.map { Triple(it.versorgNr, it.serialNr, it.equipmentNr) }.toSet()
                val geraete = p.geraete.map { it.copy(lagerort = ziel) }.filter { Triple(it.versorgNr, it.serialNr, it.equipmentNr) !in vorhanden }
                val feuerDa = d.feuerloescher.filter { it.lagerort == ziel }.map { Triple(it.bezeichnung, it.standort, it.nummer) }.toSet()
                val feuer = p.feuer.map { it.copy(lagerort = ziel) }.filter { Triple(it.bezeichnung, it.standort, it.nummer) !in feuerDa }
                val fz = p.fahrzeug?.let { neu ->
                    val alt = d.fahrzeuge.firstOrNull { it.lagerort == ziel && it.name.equals(neu.name, true) }
                    if (alt != null) neu.copy(id = alt.id, lagerort = ziel, name = alt.name, bemerkung = alt.bemerkung, kennzeichen = neu.kennzeichen.ifEmpty { alt.kennzeichen })
                    else neu.copy(lagerort = ziel)
                }
                store.importieren(ziel, geraete, feuer, fz)
                val doppelt = (p.geraete.size - geraete.size) + (p.feuer.size - feuer.size)
                val info = when {
                    fz != null -> "Fristen für „${fz.anzeigeName}“ wurden übernommen."
                    else -> "${geraete.size + feuer.size} Einträge importiert" + (if (doppelt > 0) ", $doppelt bereits vorhandene übersprungen." else ".")
                }
                onFertig(ziel, info)
            }) { Text("Importieren") }
        },
        dismissButton = { TextButton(onClick = { onFertig(null, "") }) { Text("Abbrechen") } }
    )
}

// MARK: Abgleich

@Composable
private fun SyncDialog(onSchliessen: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var name by remember { mutableStateOf(Sync.ordnerName(ctx)) }
    var aktiv by remember { mutableStateOf(Sync.aktiv(ctx)) }
    var frage by remember { mutableStateOf(false) }
    val wahl = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            Sync.setzen(ctx, uri)
            aktiv = true
            name = Sync.ordnerName(ctx)
            imHintergrund {
                val hat = store.syncHatDaten()
                haupt.post { if (hat) frage = true else store.syncHochladen() }
            }
        }
    }
    SpaltenDialog(
        onDismissRequest = onSchliessen,
        title = { Text("Abgleich") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Wähle einen Ordner in OneDrive oder Google Drive, den auch iPhone/iPad in der Dateien-App sehen, und wähle dort in PrüfMal denselben Ordner. " +
                        "Die Daten liegen als „${Sync.DATEINAME}“ darin, Fotos im Unterordner „Fotos“.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (aktiv) "Ordner: ${name ?: "gewählt"}" else "Kein Ordner gewählt",
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp)
                )
                store.syncStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Button(onClick = { wahl.launch(null) }, modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) { Text(if (aktiv) "Anderen Ordner wählen" else "Ordner wählen") }
                if (aktiv) {
                    OutlinedButton(onClick = { store.abgleichen() }, modifier = Modifier.fillMaxWidth()) { Text("Jetzt abgleichen") }
                    OutlinedButton(onClick = { store.syncUebernehmen() }, modifier = Modifier.fillMaxWidth()) { Text("Daten aus Ordner übernehmen") }
                    OutlinedButton(onClick = { store.syncHochladen() }, modifier = Modifier.fillMaxWidth()) { Text("Diese Daten in Ordner schreiben") }
                    TextButton(onClick = { Sync.trennen(ctx); aktiv = false; name = null }) { Text("Abgleich beenden", color = P.farben.ziegelrot) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSchliessen) { Text("Fertig") } }
    )
    if (frage) {
        AlertDialog(
            onDismissRequest = { frage = false },
            title = { Text("Daten im Ordner gefunden") },
            text = { Text("Im Ordner liegen schon PrüfMal-Daten (z. B. vom iPhone). Welche sollen gelten?") },
            confirmButton = { TextButton(onClick = { store.syncUebernehmen(); frage = false }) { Text("Aus Ordner übernehmen") } },
            dismissButton = { TextButton(onClick = { store.syncHochladen(); frage = false }) { Text("Diese hier behalten") } }
        )
    }
}

// MARK: Kalender

@Composable
private fun KalenderDialog(ort: String, onSchliessen: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val altAktiv = remember { Kalender.aktiv(ctx) }
    val altZiel = remember { Kalender.zielId(ctx) }
    var an by remember { mutableStateOf(altAktiv) }
    var ziel by remember { mutableLongStateOf(altZiel) }
    var recht by remember { mutableStateOf(Kalender.hatRecht(ctx)) }
    var liste by remember { mutableStateOf(Kalender.beschreibbare(ctx)) }
    val anfrage = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        recht = Kalender.hatRecht(ctx)
        if (recht) { an = true; liste = Kalender.beschreibbare(ctx) }
    }

    fun uebernehmen() {
        val termine = store.daten.termine(null)
        imHintergrund {
            if (altAktiv && (!an || ziel != altZiel)) Kalender.entfernen(ctx, altZiel)
            Kalender.setzen(ctx, an, ziel)
            if (an) Kalender.abgleichen(ctx, termine)
        }
        onSchliessen()
    }

    SpaltenDialog(
        onDismissRequest = onSchliessen,
        title = { Text("Kalender") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Termine in Kalender eintragen", modifier = Modifier.weight(1f))
                    Switch(an, { v ->
                        if (v && !recht) anfrage.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) else an = v
                    })
                }
                if (an) {
                    Text("Ziel", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                    KalenderOption("Eigener Kalender „PrüfMal“", "auf diesem Gerät", ziel == Kalender.EIGENER) { ziel = Kalender.EIGENER }
                    liste.forEach { k -> KalenderOption(k.name, k.konto, ziel == k.id) { ziel = k.id } }
                    Text("Für Outlook: dort angemeldetes Konto wählen – oder unten die .ics-Datei teilen und in Outlook öffnen.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
                TextButton(onClick = {
                    imHintergrund { val f = Export.ics(ctx, store.daten.termine(ort)); haupt.post { Export.teilen(ctx, f) } }
                }, modifier = Modifier.padding(top = 6.dp)) { Icon(Icons.Filled.Share, null); Text(" .ics-Datei für „$ort“ teilen") }
            }
        },
        confirmButton = { TextButton(onClick = ::uebernehmen) { Text("Übernehmen") } },
        dismissButton = { TextButton(onClick = onSchliessen) { Text("Abbrechen") } }
    )
}

@Composable
private fun KalenderOption(titel: String, unter: String, gew: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(gew, onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(gew, null)
        Column(Modifier.padding(start = 6.dp)) {
            Text(titel)
            if (unter.isNotEmpty()) Text(unter, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// MARK: Backup

@Composable
private fun BackupDialog(onSchliessen: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var liste by remember { mutableStateOf<List<Backup.Info>?>(null) }
    var meldung by remember { mutableStateOf<String?>(null) }
    var frage by remember { mutableStateOf<Backup.Info?>(null) }
    fun laden() = imHintergrund { val l = try { Backup.liste(ctx) } catch (e: Exception) { emptyList() }; haupt.post { liste = l } }
    LaunchedEffect(Unit) { laden() }
    fun zeit(ms: Long) = fmtDatum(ms, lang = true) + " " + Formate.text(Formate.uhrzeit, ms)
    val naechster = Backup.naechsterTermin()

    SpaltenDialog(
        onDismissRequest = onSchliessen,
        title = { Text("Backup") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val l = liste
                when {
                    l == null -> Text("Wird geladen …")
                    l.isEmpty() -> Text("Noch kein Backup vorhanden.")
                    else -> {
                        val b = l.first()
                        Text("Letztes Backup: ${zeit(b.erstellt)}", fontWeight = FontWeight.SemiBold)
                        Text("von ${b.geraet} (${if (b.automatisch) "automatisch" else "manuell"}) · ${if (b.imOrdner) "Abgleich-Ordner" else "nur dieses Gerät"}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("Nächstes automatisches: %02d.%02d.%d 20:00".format(naechster.dayOfMonth, naechster.monthValue, naechster.year),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                Button(onClick = {
                    val d = store.daten
                    imHintergrund {
                        val ok = Backup.erstellen(ctx, d, automatisch = false)
                        haupt.post { meldung = if (ok) "Backup erstellt." else "Backup konnte nicht gespeichert werden."; laden() }
                    }
                }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Icon(Icons.Filled.Backup, null); Text(" Jetzt Backup erstellen") }
                Text("Automatisch am letzten Tag des Monats um 20:00 – auf Android auch bei geschlossener App. Hat schon ein anderes Gerät das Backup " +
                    "für den Monat gemacht, wird keins doppelt angelegt. Backups liegen im Abgleich-Ordner unter „Backups“. Fotos werden nicht mitgesichert.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                if (!l.isNullOrEmpty()) {
                    Text("Wiederherstellen", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                    l.forEach { b ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { frage = b }.padding(vertical = 6.dp, horizontal = 4.dp)) {
                            Text(zeit(b.erstellt))
                            Text("${b.geraet} · ${if (b.automatisch) "automatisch" else "manuell"} · ${if (b.imOrdner) "Abgleich-Ordner" else "nur dieses Gerät"}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSchliessen) { Text("Fertig") } }
    )
    frage?.let { b ->
        AlertDialog(
            onDismissRequest = { frage = null },
            title = { Text("Backup wiederherstellen?") },
            text = { Text("Alle aktuellen Daten werden durch das Backup vom ${zeit(b.erstellt)} ersetzt – auch auf den anderen Geräten. Der jetzige Stand wird vorher gesichert.") },
            confirmButton = {
                TextButton(onClick = {
                    frage = null
                    val aktuell = store.daten
                    imHintergrund {
                        Backup.erstellen(ctx, aktuell, automatisch = false)
                        val d = Backup.inhalt(ctx, b)
                        haupt.post {
                            if (d != null) { store.wiederherstellen(d); meldung = "Backup wiederhergestellt. Der vorherige Stand wurde gesichert." }
                            else meldung = "Backup konnte nicht gelesen werden."
                            laden()
                        }
                    }
                }) { Text("Wiederherstellen", color = P.farben.ziegelrot) }
            },
            dismissButton = { TextButton(onClick = { frage = null }) { Text("Abbrechen") } }
        )
    }
    meldung?.let { m -> AlertDialog(onDismissRequest = { meldung = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { meldung = null }) { Text("OK") } }) }
}

// MARK: Fahrzeuge exportieren (anklicken)

@Composable
private fun FahrzeugExportDialog(ort: String, onFertig: (ExportTabelle?, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var alleOrte by remember { mutableStateOf(false) }
    val liste = store.daten.fahrzeuge.filter { alleOrte || it.lagerort == ort }.sortedWith(compareBy({ it.lagerort }, { it.name }))
    var auswahl by remember { mutableStateOf(store.daten.fahrzeuge.filter { it.lagerort == ort }.map { it.id }.toSet()) }

    fun tabelle(): ExportTabelle? {
        val g = liste.filter { it.id in auswahl }
        if (g.isEmpty()) return null
        return if (g.size == 1) Export.fahrzeug(g[0]) else Export.fahrzeuge("${if (alleOrte) "Alle Lagerorte" else ort} - Fahrzeuge", g)
    }

    SpaltenDialog(
        onDismissRequest = { onFertig(null, true) },
        title = { Text("Fahrzeuge exportieren") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(!alleOrte, { alleOrte = false }, label = { Text(ort) })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(alleOrte, { alleOrte = true; auswahl = auswahl + store.daten.fahrzeuge.map { it.id } }, label = { Text("Alle Lagerorte") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${liste.count { it.id in auswahl }} gewählt", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { auswahl = auswahl + liste.map { it.id } }) { Text("Alle") }
                    TextButton(onClick = { auswahl = auswahl - liste.map { it.id }.toSet() }) { Text("Keine") }
                }
                liste.forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { auswahl = if (f.id in auswahl) auswahl - f.id else auswahl + f.id },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(f.id in auswahl, { an -> auswahl = if (an) auswahl + f.id else auswahl - f.id })
                        Column {
                            Text(if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} · ${f.name}")
                            Text(f.lagerort + if (f.faelligAnzahl > 0) " · ${f.faelligAnzahl} fällig" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (liste.isEmpty()) Text("Keine Fahrzeuge vorhanden.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Im PDF steht beim Standort der Karten-Link – im PDF-Viewer antippen.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onFertig(tabelle(), false) }, enabled = liste.any { it.id in auswahl }) { Text("CSV") }
                TextButton(onClick = { onFertig(tabelle(), true) }, enabled = liste.any { it.id in auswahl }) { Text("PDF", fontWeight = FontWeight.Bold) }
            }
        },
        dismissButton = { TextButton(onClick = { onFertig(null, true) }) { Text("Abbrechen") } }
    )
}
