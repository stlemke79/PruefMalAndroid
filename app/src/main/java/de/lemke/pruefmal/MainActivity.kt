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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Erinnerungen.einplanen(this)
        Backup.einplanen(this)
        setContent { App() }
    }

    override fun onResume() {
        super.onResume()
        Store.get(this).abgleichen()
        thread {
            Erinnerungen.jetztPruefen(applicationContext)
            Backup.pruefen(applicationContext)          // Monats-Backup fällig? (ggf. nachholen)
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
        var ort by rememberSaveable { mutableStateOf(ui.getString("ort", "") ?: "") }
        if (d.lagerorte.isNotEmpty() && ort !in d.lagerorte) ort = d.lagerorte.first()
        LaunchedEffect(ort) { ui.edit().putString("ort", ort).apply() }
        var reiter by rememberSaveable { mutableStateOf("kalmat") }
        val fahrzeuge = d.fahrzeuge.filter { it.lagerort == ort }
        if (reiter.startsWith("fz:") && fahrzeuge.none { "fz:" + it.id == reiter }) reiter = "kalmat"

        // Dialog-Zustände
        var geraetEdit by remember { mutableStateOf<Pair<Geraet, Boolean>?>(null) }
        var feuerEdit by remember { mutableStateOf<Pair<Feuerloescher, Boolean>?>(null) }
        var fahrzeugEdit by remember { mutableStateOf<Fahrzeug?>(null) }
        var fristEdit by remember { mutableStateOf<Pair<Fahrzeug, Frist>?>(null) }
        var neuesFahrzeug by remember { mutableStateOf(false) }
        var neuerOrt by remember { mutableStateOf(false) }
        var ortLoeschen by remember { mutableStateOf(false) }
        var syncOffen by remember { mutableStateOf(false) }
        var backupOffen by remember { mutableStateOf(false) }
        var fzExport by remember { mutableStateOf(false) }
        var kalenderOffen by remember { mutableStateOf(false) }
        var darstellungOffen by remember { mutableStateOf(false) }
        var importPaket by remember { mutableStateOf<Import.Paket?>(null) }
        var meldung by remember { mutableStateOf<String?>(null) }
        var fotoGross by remember { mutableStateOf<Bitmap?>(null) }
        var menue by remember { mutableStateOf(false) }

        // Benachrichtigungen erlauben (Android 13+)
        val benachrichtigung = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            if (Build.VERSION.SDK_INT >= 33 && !Erinnerungen.darf(ctx)) benachrichtigung.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val importWahl = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) thread {
                val e = Import.lesen(ctx, uri)
                haupt.post {
                    when (e) {
                        is Import.Ergebnis.Ok -> importPaket = e.paket
                        is Import.Ergebnis.Fehler -> meldung = e.text
                    }
                }
            }
        }

        fun zielOeffnen(z: Ziel) {
            when (z) {
                is Ziel.GeraetZiel -> geraetEdit = (d.geraete.firstOrNull { it.id == z.g.id } ?: z.g) to false
                is Ziel.FeuerZiel -> feuerEdit = (d.feuerloescher.firstOrNull { it.id == z.f.id } ?: z.f) to false
                is Ziel.FristZiel -> d.fahrzeuge.firstOrNull { it.id == z.fahrzeugId }?.let { fz ->
                    fristEdit = fz to (fz.fristen.firstOrNull { it.id == z.frist.id } ?: z.frist)
                }
            }
        }

        fun exportieren(pdf: Boolean) {
            val tab: ExportTabelle = when {
                reiter == "plan" -> Export.plan("$ort - Prüfplan", d.termine(ort))
                reiter == "standorte" -> {
                    val alle = ui.getBoolean("standorteAlle", false)
                    Export.standorte(if (alle) "Alle Lagerorte" else ort, d.fahrzeuge.filter { alle || it.lagerort == ort })
                }
                reiter == "feuer" -> Export.feuer(ort, d.feuerloescher.filter { it.lagerort == ort })
                reiter.startsWith("fz:") -> Export.fahrzeug(fahrzeuge.first { "fz:" + it.id == reiter })
                else -> Export.kalmat(ort, d.geraete.filter { it.lagerort == ort }.sortedBy { it.naechstePruefung?.index ?: Int.MAX_VALUE })
            }
            thread {
                try {
                    val f = if (pdf) Export.pdf(ctx, tab) else Export.csv(ctx, tab)
                    haupt.post { Export.teilen(ctx, f) }
                } catch (e: Exception) {
                    haupt.post { meldung = "Export fehlgeschlagen: ${e.localizedMessage}" }
                }
            }
        }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            floatingActionButton = {
                if (ort.isNotEmpty() && (reiter == "kalmat" || reiter == "feuer")) {
                    FloatingActionButton(
                        onClick = {
                            if (reiter == "kalmat") geraetEdit = Geraet(lagerort = ort) to true
                            else feuerEdit = Feuerloescher(lagerort = ort) to true
                        },
                        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary
                    ) { Icon(Icons.Filled.Add, if (reiter == "kalmat") "Neues Material" else "Neuer Feuerlöscher") }
                }
            }
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).navigationBarsPadding()) {
                // Kopf: Lagerort mittig, Menü rechts
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                    if (store.syncStatus != null && Sync.aktiv(ctx)) {
                        IconButton(onClick = { syncOffen = true }, modifier = Modifier.align(Alignment.CenterStart)) {
                            Icon(Icons.Filled.Sync, "Abgleich", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (d.lagerorte.isNotEmpty()) {
                        LagerortChip(ort, d, Modifier.align(Alignment.Center), onWahl = { ort = it }, onNeu = { neuerOrt = true }, onLoeschen = {
                            if (store.ortIstLeer(ort)) ortLoeschen = true
                            else meldung = "„$ort“ enthält noch Einträge. Erst Material, Feuerlöscher und Fahrzeuge löschen."
                        })
                    }
                    Box(Modifier.align(Alignment.CenterEnd)) {
                        IconButton(onClick = { menue = true }) { Icon(Icons.Filled.MoreVert, "Menü") }
                        DropdownMenu(menue, { menue = false }) {
                            val an = ort.isNotEmpty()
                            MenuEintrag("Als PDF exportieren", Icons.Filled.PictureAsPdf, an) { menue = false; exportieren(true) }
                            MenuEintrag("Als CSV exportieren", Icons.Filled.TableChart, an) { menue = false; exportieren(false) }
                            MenuEintrag("Termine als .ics (Outlook)", Icons.Filled.Event, an) {
                                menue = false
                                thread { val f = Export.ics(ctx, d.termine(ort)); haupt.post { Export.teilen(ctx, f) } }
                            }
                            MenuEintrag("Fahrzeuge exportieren …", Icons.Filled.LocalShipping, an) { menue = false; fzExport = true }
                            HorizontalDivider()
                            MenuEintrag("Importieren (Excel, CSV, PDF)", Icons.Filled.FileOpen) { menue = false; importWahl.launch(arrayOf("*/*")) }
                            val n = store.letzterImportAnzahl
                            if (n > 0) MenuEintrag("Letzten Import rückgängig ($n)", Icons.AutoMirrored.Filled.Undo) {
                                menue = false; store.importRueckgaengig(); meldung = "Letzter Import wurde entfernt."
                            }
                            HorizontalDivider()
                            MenuEintrag("Abgleich mit iPhone/iPad", Icons.Filled.Sync) { menue = false; syncOffen = true }
                            MenuEintrag("Backup", Icons.Filled.Backup) { menue = false; backupOffen = true }
                            MenuEintrag("Kalender", Icons.Filled.CalendarMonth) { menue = false; kalenderOffen = true }
                            MenuEintrag("Darstellung", Icons.Filled.DarkMode) { menue = false; darstellungOffen = true }
                        }
                    }
                }

                if (d.lagerorte.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(Icons.Filled.Warehouse, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
                        Text("Willkommen bei PrüfMal", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 12.dp))
                        Text("Lege zuerst einen Lagerort an (z. B. ELKO) oder importiere eine Liste.", textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp, bottom = 20.dp))
                        Button(onClick = { neuerOrt = true }) { Icon(Icons.Filled.Add, null); Text(" Lagerort anlegen") }
                        OutlinedButton(onClick = { importWahl.launch(arrayOf("*/*")) }, modifier = Modifier.padding(top = 8.dp)) { Text("Liste importieren") }
                        TextButton(onClick = { syncOffen = true }, modifier = Modifier.padding(top = 8.dp)) { Text("Daten vom iPhone/iPad holen") }
                    }
                } else {
                    // Reiter
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                        item { ReiterChip("Prüfplan", Icons.Filled.CalendarMonth, reiter == "plan", d.termine(ort).count { it.status == Status.UEBERFAELLIG || it.status == Status.FAELLIG }) { reiter = "plan" } }
                        item { ReiterChip("Standorte", Icons.Filled.Map, reiter == "standorte", 0) { reiter = "standorte" } }
                        item { ReiterChip("Kal-Mat", Icons.Filled.Build, reiter == "kalmat", d.geraete.count { it.lagerort == ort && it.istFaellig }) { reiter = "kalmat" } }
                        item { ReiterChip("Feuerlöscher", Icons.Filled.LocalFireDepartment, reiter == "feuer", d.feuerloescher.count { it.lagerort == ort && it.istFaellig }) { reiter = "feuer" } }
                        items(fahrzeuge, key = { it.id }) { fz ->
                            ReiterChip(fz.anzeigeName, Icons.Filled.LocalShipping, reiter == "fz:" + fz.id, fz.faelligAnzahl) { reiter = "fz:" + fz.id }
                        }
                        item { ReiterChip("Fahrzeug", Icons.Filled.Add, false, 0) { neuesFahrzeug = true } }
                    }
                    Box(Modifier.weight(1f)) {
                        when {
                            reiter == "plan" -> PlanAnsicht(ort, ::zielOeffnen) { kalenderOffen = true }
                            reiter == "standorte" -> StandorteAnsicht(ort) { fz ->
                                if (fz.lagerort != ort) ort = fz.lagerort
                                reiter = "fz:" + fz.id
                            }
                            reiter == "feuer" -> FeuerListe(ort) { feuerEdit = it to false }
                            reiter.startsWith("fz:") -> fahrzeuge.firstOrNull { "fz:" + it.id == reiter }?.let { fz ->
                                FahrzeugAnsicht(fz, onBearbeiten = { fahrzeugEdit = fz }, onFrist = { fr -> fristEdit = fz to fr })
                            }
                            else -> KalMatListe(ort, onBearbeiten = { geraetEdit = it to false }, onFoto = { id ->
                                thread { val b = Fotos.laden(ctx, id); haupt.post { fotoGross = b } }
                            })
                        }
                    }
                }
            }
        }

        // MARK: Dialoge
        geraetEdit?.let { e -> key(e.first.id) { GeraetEditor(e.first, e.second) { geraetEdit = null } } }
        feuerEdit?.let { e -> key(e.first.id) { FeuerEditor(e.first, e.second) { feuerEdit = null } } }
        fahrzeugEdit?.let { fz -> FahrzeugEditor(fz) { fahrzeugEdit = null } }
        fristEdit?.let { e -> key(e.first.id + e.second.id) { FristEditor(e.first, e.second) { fristEdit = null } } }
        fotoGross?.let { FotoVollbild(it) { fotoGross = null } }

        if (neuesFahrzeug) FahrzeugNeuDialog(ort) { fz ->
            neuesFahrzeug = false
            if (fz != null) { store.fahrzeugSpeichern(fz); reiter = "fz:" + fz.id }
        }
        if (neuerOrt) TextEingabeDialog("Neuer Lagerort", "Name des Lagerorts (z. B. ELKO)", knopf = "Anlegen",
            onFertig = { n ->
                if (store.ortAnlegen(n)) { ort = n.trim(); reiter = "kalmat" } else meldung = "Lagerort „$n“ gibt es schon."
                neuerOrt = false
            }, onAbbrechen = { neuerOrt = false })
        if (ortLoeschen) BestaetigenDialog("Lagerort löschen?", "„$ort“ wird entfernt.", "Löschen",
            { store.ortLoeschen(ort); ortLoeschen = false }, { ortLoeschen = false })
        importPaket?.let { p ->
            ImportDialog(p, ort, onFertig = { ziel, info ->
                importPaket = null
                if (ziel != null) {
                    ort = ziel
                    reiter = when {
                        p.fahrzeug != null -> "fz:" + (store.daten.fahrzeuge.lastOrNull { it.lagerort == ziel && it.name == p.fahrzeug.name }?.id ?: "")
                        p.istFeuer -> "feuer"
                        else -> "kalmat"
                    }
                    meldung = info
                }
            })
        }
        if (syncOffen) SyncDialog { syncOffen = false }
        if (backupOffen) BackupDialog { backupOffen = false }
        if (fzExport) FahrzeugExportDialog(ort) { tab, pdf ->
            fzExport = false
            if (tab != null) thread {
                try {
                    val f = if (pdf) Export.pdf(ctx, tab) else Export.csv(ctx, tab)
                    haupt.post { Export.teilen(ctx, f) }
                } catch (e: Exception) { haupt.post { meldung = "Export fehlgeschlagen." } }
            }
        }
        if (kalenderOffen) KalenderDialog(ort) { kalenderOffen = false }
        if (darstellungOffen) {
            AlertDialog(
                onDismissRequest = { darstellungOffen = false },
                title = { Text("Darstellung") },
                text = {
                    Column {
                        listOf("system" to "Wie System", "hell" to "Hell", "dunkel" to "Dunkel").forEach { (k, t) ->
                            Row(Modifier.fillMaxWidth().selectable(darstellung == k) {
                                darstellung = k; ui.edit().putString("darstellung", k).apply()
                            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(darstellung == k, null); Text("  $t")
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { darstellungOffen = false }) { Text("Fertig") } }
            )
        }
        meldung?.let { m ->
            AlertDialog(onDismissRequest = { meldung = null }, text = { Text(m) }, confirmButton = { TextButton(onClick = { meldung = null }) { Text("OK") } })
        }
    }
}

@Composable
private fun MenuEintrag(text: String, icon: ImageVector, aktiv: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, leadingIcon = { Icon(icon, null) }, enabled = aktiv, onClick = onClick)
}

@Composable
private fun LagerortChip(ort: String, d: Daten, modifier: Modifier, onWahl: (String) -> Unit, onNeu: () -> Unit, onLoeschen: () -> Unit) {
    var offen by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface)
                .border(BorderStroke(1.dp, P.farben.rand), RoundedCornerShape(50))
                .clickable { offen = true }
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Lagerort wählen: ", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            Text(ort, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, fontSize = 16.sp)
            Icon(Icons.Filled.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(offen, { offen = false }) {
            d.lagerorte.forEach { o ->
                val n = d.anzahlFaellig(o)
                DropdownMenuItem(
                    text = { Text(o, fontWeight = if (o == ort) FontWeight.Bold else FontWeight.Normal) },
                    leadingIcon = { if (o == ort) Icon(Icons.Filled.Check, null) else Spacer(Modifier.size(24.dp)) },
                    trailingIcon = { if (n > 0) Badge(containerColor = P.farben.ocker) { Text("$n") } },
                    onClick = { onWahl(o); offen = false }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(text = { Text("Neuer Lagerort …") }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { offen = false; onNeu() })
            DropdownMenuItem(text = { Text("„$ort“ löschen", color = P.farben.ziegelrot) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = P.farben.ziegelrot) },
                onClick = { offen = false; onLoeschen() })
        }
    }
}

@Composable
private fun ReiterChip(text: String, icon: ImageVector, gewaehlt: Boolean, faellig: Int, onClick: () -> Unit) {
    val form = RoundedCornerShape(50)
    val farbe = MaterialTheme.colorScheme.primary
    Row(
        Modifier.clip(form)
            .background(if (gewaehlt) farbe else MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.dp, if (gewaehlt) farbe else P.farben.rand), form)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val vorne = if (gewaehlt) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        Icon(icon, null, tint = vorne, modifier = Modifier.size(18.dp))
        Text(" $text", color = vorne, fontWeight = if (gewaehlt) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (faellig > 0) {
            Box(Modifier.padding(start = 6.dp).size(20.dp).clip(CircleShape).background(P.farben.ocker), contentAlignment = Alignment.Center) {
                Text("$faellig", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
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
            thread {
                val hat = store.syncHatDaten()
                haupt.post { if (hat) frage = true else store.syncHochladen() }
            }
        }
    }
    AlertDialog(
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
        thread {
            if (altAktiv && (!an || ziel != altZiel)) Kalender.entfernen(ctx, altZiel)
            Kalender.setzen(ctx, an, ziel)
            if (an) Kalender.abgleichen(ctx, termine)
        }
        onSchliessen()
    }

    AlertDialog(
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
                    thread { val f = Export.ics(ctx, store.daten.termine(ort)); haupt.post { Export.teilen(ctx, f) } }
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
    fun laden() = thread { val l = Backup.liste(ctx); haupt.post { liste = l } }
    LaunchedEffect(Unit) { laden() }
    fun zeit(ms: Long) = fmtDatum(ms, lang = true) + " " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMANY).format(java.util.Date(ms))
    val naechster = Backup.naechsterTermin()

    AlertDialog(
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
                    thread {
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
                    thread {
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

    AlertDialog(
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
