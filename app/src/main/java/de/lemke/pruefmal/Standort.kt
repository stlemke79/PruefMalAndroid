package de.lemke.pruefmal

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.Locale
import kotlin.concurrent.thread

// MARK: Standort holen (nur im Moment der Abgabe, kein Tracking)

object Geo {
    private val haupt = Handler(Looper.getMainLooper())

    fun hatRecht(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Einmalige Position; Ergebnis auf dem Hauptthread */
    @SuppressLint("MissingPermission")
    fun position(ctx: Context, fertig: (Location?) -> Unit) {
        if (!hatRecht(ctx)) { fertig(null); return }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val anbieter = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).firstOrNull {
            try { lm.isProviderEnabled(it) } catch (e: Exception) { false }
        }
        if (anbieter == null) { fertig(null); return }
        try {
            LocationManagerCompat.getCurrentLocation(lm, anbieter, android.os.CancellationSignal(), ContextCompat.getMainExecutor(ctx)) { l ->
                fertig(l ?: try { lm.getLastKnownLocation(anbieter) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) } catch (e: Exception) { null })
            }
        } catch (e: Exception) { fertig(null) }
    }

    /** Koordinate → „Kaserne/Straße, Stadt“ (im Hintergrund aufrufen) */
    @Suppress("DEPRECATION")
    fun adresse(ctx: Context, lat: Double, lon: Double): String? = try {
        Geocoder(ctx, Locale.GERMANY).getFromLocation(lat, lon, 1)?.firstOrNull()?.let { a ->
            val strasse = listOfNotNull(a.thoroughfare, a.subThoroughfare).joinToString(" ")
            listOfNotNull(a.featureName?.takeIf { it != a.subThoroughfare && it != strasse }, strasse.ifEmpty { null }, a.locality)
                .distinct().joinToString(", ").ifEmpty { null }
        }
    } catch (e: Exception) { null }

    /** Text → Koordinate (im Hintergrund aufrufen) */
    @Suppress("DEPRECATION")
    fun koordinate(ctx: Context, text: String): Pair<Double, Double>? = try {
        Geocoder(ctx, Locale.GERMANY).getFromLocationName(text, 1)?.firstOrNull()?.let { it.latitude to it.longitude }
    } catch (e: Exception) { null }

    fun kartenLink(lat: Double, lon: Double) = "https://maps.google.com/?q=%.6f,%.6f".format(Locale.US, lat, lon)

    fun nachHaupt(f: () -> Unit) { haupt.post(f) }
}

// MARK: Abgabe eines Fahrzeugs – Ort einmal für mehrere Fristen

@Composable
fun FahrzeugAbgabeDialog(fz: Fahrzeug, start: Frist?, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    var ort by remember { mutableStateOf("") }
    var gpsOrt by remember { mutableStateOf<String?>(null) }
    var koord by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var sucht by remember { mutableStateOf(false) }
    var hinweis by remember { mutableStateOf<String?>(null) }
    // Was wird abgegeben? Vorauswahl: diese Frist bzw. die eingesteuerten
    var wahl by remember { mutableStateOf(FristenWahl.aus(fz, start?.id) { it.eingesteuertAm != null && it.abgegebenAm == null }) }

    fun holen() {
        sucht = true
        Geo.position(ctx) { l ->
            if (l == null) {
                sucht = false
                hinweis = if (Geo.hatRecht(ctx)) "Standort konnte nicht ermittelt werden (GPS an?). Bitte Ort eintippen."
                else "Kein Zugriff auf den Standort – bitte erlauben oder Ort eintippen."
                return@position
            }
            thread {
                val text = Geo.adresse(ctx, l.latitude, l.longitude) ?: "%.5f, %.5f".format(Locale.US, l.latitude, l.longitude)
                Geo.nachHaupt { koord = l.latitude to l.longitude; gpsOrt = text; ort = text; sucht = false; hinweis = null }
            }
        }
    }
    val erlaubnis = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Geo.hatRecht(ctx)) holen() else hinweis = "Kein Zugriff auf den Standort – Ort bitte eintippen."
    }

    fun abgeben() {
        val text = ort.trim()
        sucht = true
        thread {
            val k = koord ?: if (text.isNotEmpty()) Geo.koordinate(ctx, text) else null
            Geo.nachHaupt {
                val jetzt = System.currentTimeMillis()
                store.daten.fahrzeuge.firstOrNull { it.id == fz.id }?.fristen
                    ?.filter { it.id in wahl.ids(fz) }
                    ?.forEach { fr ->
                        store.fristSpeichern(fz.id, fr.copy(abgegebenAm = jetzt, abgabeOrt = text, abgabeLat = k?.first, abgabeLon = k?.second))
                    }
                sucht = false
                onFertig()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!sucht) onFertig() },
        title = { Text("Abgegeben – ${fz.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Wo wurde ${fz.name} abgegeben?", modifier = Modifier.padding(bottom = 8.dp))
                OutlinedTextField(ort, { v -> ort = v; if (v != gpsOrt) { koord = null; gpsOrt = null } },
                    label = { Text("Ort, z. B. Burg oder Kaserne") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = {
                        if (Geo.hatRecht(ctx)) holen()
                        else erlaubnis.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    enabled = !sucht, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) {
                    if (sucht) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.MyLocation, null)
                    Text("  Aktuellen Standort übernehmen")
                }
                koord?.let { (a, b) ->
                    Text("%.5f, %.5f".format(Locale.US, a, b), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                Text(hinweis ?: "Vor Ort: „Aktueller Standort“. Nachträglich: Stadt oder Adresse eintippen – die App sucht den Ort für die Karte.",
                    style = MaterialTheme.typography.bodySmall, color = if (hinweis != null) P.farben.ziegelrot else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
                FristenWahlAuswahl(fz, wahl) { wahl = it }
            }
        },
        confirmButton = { TextButton(onClick = ::abgeben, enabled = !sucht && !wahl.leer) { Text("Abgeben", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onFertig, enabled = !sucht) { Text("Abbrechen") } }
    )
}

// MARK: Ort nachträglich ändern – alle zusammen abgegebenen Fristen, Kartenpunkt neu

@Composable
fun OrtAendernDialog(fz: Fahrzeug, onFertig: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val start = remember { fz.standort }
    var ort by remember { mutableStateOf(if (start.ort == "unbekannt") "" else start.ort) }
    var koord by remember { mutableStateOf(if (start.lat != null && start.lon != null) start.lat to start.lon else null) }
    var bekannterOrt by remember { mutableStateOf<String?>(if (koord != null) ort else null) }
    var sucht by remember { mutableStateOf(false) }
    var hinweis by remember { mutableStateOf<String?>(null) }
    var ohnePunkt by remember { mutableStateOf(false) }   // Ort nicht gefunden → zweites Tippen sichert ohne Kartenpunkt

    fun holen() {
        sucht = true
        Geo.position(ctx) { l ->
            if (l == null) {
                sucht = false
                hinweis = if (Geo.hatRecht(ctx)) "Standort konnte nicht ermittelt werden (GPS an?). Bitte Ort eintippen."
                else "Kein Zugriff auf den Standort – bitte erlauben oder Ort eintippen."
                return@position
            }
            thread {
                val text = Geo.adresse(ctx, l.latitude, l.longitude) ?: "%.5f, %.5f".format(Locale.US, l.latitude, l.longitude)
                Geo.nachHaupt { koord = l.latitude to l.longitude; bekannterOrt = text; ort = text; sucht = false; hinweis = null; ohnePunkt = false }
            }
        }
    }
    val erlaubnis = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (Geo.hatRecht(ctx)) holen() else hinweis = "Kein Zugriff auf den Standort – Ort bitte eintippen."
    }

    fun sichern() {
        val text = ort.trim()
        sucht = true
        thread {
            val k = koord ?: if (ohnePunkt) null else Geo.koordinate(ctx, text)
            Geo.nachHaupt {
                sucht = false
                if (k == null && !ohnePunkt) {
                    hinweis = "„$text“ wurde auf der Karte nicht gefunden. Genauer eintippen (z. B. mit Stadt) – oder ohne Kartenpunkt sichern."
                    ohnePunkt = true
                    return@nachHaupt
                }
                val aktuell = store.daten.fahrzeuge.firstOrNull { it.id == fz.id }
                if (aktuell != null) {
                    val ids = aktuell.standort.fristen.toSet()
                    aktuell.fristen.filter { it.id in ids && it.abgegebenAm != null }.forEach { fr ->
                        store.fristSpeichern(fz.id, fr.copy(abgabeOrt = text, abgabeLat = k?.first, abgabeLon = k?.second))
                    }
                }
                onFertig()
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!sucht) onFertig() },
        title = { Text("Ort ändern – ${fz.name}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(ort, { v -> ort = v; ohnePunkt = false; if (v != bekannterOrt) { koord = null; bekannterOrt = null } },
                    label = { Text("Ort, z. B. Burg oder Kaserne") }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = {
                        if (Geo.hatRecht(ctx)) holen()
                        else erlaubnis.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    },
                    enabled = !sucht, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                ) {
                    if (sucht) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.MyLocation, null)
                    Text("  Aktuellen Standort übernehmen")
                }
                koord?.let { (a, b) ->
                    Text("%.5f, %.5f".format(Locale.US, a, b), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                Text(hinweis ?: "Gilt für alle dort abgegebenen Fristen (${start.fristen.joinToString(", ") { fristName(it) }}). Beim Sichern sucht die App den Ort neu für die Karte.",
                    style = MaterialTheme.typography.bodySmall, color = if (hinweis != null) P.farben.ziegelrot else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = ::sichern, enabled = !sucht && ort.isNotBlank()) {
                Text(if (ohnePunkt) "Ohne Kartenpunkt sichern" else "Sichern", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onFertig, enabled = !sucht) { Text("Abbrechen") } }
    )
}

// MARK: Reiter „Standorte“

@Composable
fun StandorteAnsicht(
    ort: String, mitAuswahl: Boolean = true, kopf: (@Composable () -> Unit)? = null,
    karteZeigen: Boolean = true, antippen: ((Fahrzeug) -> Unit)? = null, onFahrzeug: (Fahrzeug) -> Unit
) {
    val ctx = LocalContext.current
    val store = remember { Store.get(ctx) }
    val ui = remember { ctx.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var alleOrte by rememberSaveable { mutableStateOf(ui.getBoolean("standorteAlle", false)) }
    var empfaenger by remember { mutableStateOf(ui.getString("zugfuehrerMail", "") ?: "") }
    var empfaengerDialog by remember { mutableStateOf(false) }
    var fokus by remember { mutableStateOf<String?>(null) }
    var ortAendern by remember { mutableStateOf<Fahrzeug?>(null) }

    if (!mitAuswahl) alleOrte = ort.isEmpty()      // Lagerort kommt von außen ("" = alle)
    val fahrzeuge = store.daten.fahrzeuge
    val liste = remember(fahrzeuge, alleOrte, ort) {
        fahrzeuge.filter { alleOrte || it.lagerort == ort }.sortedWith(compareBy({ it.standort.amLagerort }, { it.lagerort }, { it.name }))
    }
    val pins = remember(liste) { liste.filter { !it.standort.amLagerort && it.standort.hatKoordinaten } }

    fun mail(fahrzeuge: List<Fahrzeug>) {
        fun zeile(f: Fahrzeug): String {
            val s = f.standort
            val name = (if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} · ${f.name}") + " (Lagerort ${f.lagerort})"
            if (s.amLagerort) return "• $name\n   Standort: am Lagerort"
            var z = "• $name\n   Standort: ${s.ort}"
            z += "\n   Abgegeben am ${s.seit?.let { fmtDatum(it) } ?: "–"} zur ${s.fristen.joinToString(", ")}"
            if (s.lat != null && s.lon != null) z += "\n   Karte: ${Geo.kartenLink(s.lat, s.lon)}"
            return z
        }
        val betreff = if (fahrzeuge.size == 1) {
            val f = fahrzeuge.first(); val s = f.standort
            val n = if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} ${f.name}"
            "Standortmeldung $n – " + if (s.amLagerort) "am Lagerort ${f.lagerort}" else "abgegeben zur ${s.fristen.joinToString(", ")}"
        } else "Standortmeldung Fahrzeuge ${if (alleOrte) "alle Lagerorte" else ort} – Stand ${fmtDatum(System.currentTimeMillis())}"
        // förmlich – geht an den Zugführer; Signatur kommt aus der Mail-App
        val text = (listOf("Guten Tag,", "",
            if (fahrzeuge.size == 1) "hiermit melde ich den aktuellen Standort des Fahrzeugs:" else "hiermit melde ich die aktuellen Standorte der Fahrzeuge:", "",
            fahrzeuge.joinToString("\n\n", transform = ::zeile),
            "", "Für Rückfragen stehe ich gern zur Verfügung.", "", "Mit kameradschaftlichem Gruß")).joinToString("\n")
        val an = empfaenger.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val uri = Uri.parse("mailto:" + an.joinToString(",") + "?subject=" + Uri.encode(betreff) + "&body=" + Uri.encode(text))
        val i = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra(Intent.EXTRA_EMAIL, an.toTypedArray())
            putExtra(Intent.EXTRA_SUBJECT, betreff)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try { ctx.startActivity(i) } catch (e: Exception) {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"; putExtra(Intent.EXTRA_SUBJECT, betreff); putExtra(Intent.EXTRA_TEXT, text)
            }, "Senden"))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val breit = maxWidth >= 700.dp
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)) {
            if (kopf != null) item { kopf() }
            if (mitAuswahl) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(!alleOrte, { alleOrte = false; ui.edit().putBoolean("standorteAlle", false).apply() }, label = { Text(ort) })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(alleOrte, { alleOrte = true; ui.edit().putBoolean("standorteAlle", true).apply() }, label = { Text("Alle Lagerorte") })
                }
            }
            item {
                if (!karteZeigen) Spacer(Modifier.height(4.dp))
                else if (pins.isEmpty()) {
                    LeerHinweis(Icons.Filled.Map, "Kein Fahrzeug unterwegs",
                        "Alle Fahrzeuge stehen am Lagerort. Beim „Abgegeben“ einer Frist wird der Standort hier eingetragen.")
                } else {
                    Karte(Modifier.padding(bottom = 10.dp).height(if (breit) 380.dp else 280.dp)) {
                        StandortKarte(pins, fokus, Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)))
                    }
                }
            }
            items(liste.size, key = { liste[it].id }) { i ->
                val f = liste[i]
                val s = f.standort
                // grau am Lagerort, farbig nur unterwegs
                val farbe = if (s.amLagerort) MaterialTheme.colorScheme.onSurfaceVariant else P.farben.stahlblau
                // eine durchgehende Karte wie in den anderen Listen (oben/unten gerundet, Trennlinien)
                val form = when {
                    liste.size == 1 -> RoundedCornerShape(14.dp)
                    i == 0 -> RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp)
                    i == liste.size - 1 -> RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)
                    else -> RoundedCornerShape(0.dp)
                }
                val ortText = if (s.amLagerort) "am Lagerort ${f.lagerort}" else s.ort
                val icon = when { s.amLagerort -> Icons.Filled.Home; s.hatKoordinaten -> Icons.Filled.Place; else -> Icons.Filled.LocationOff }
                Column(Modifier.clip(form).background(MaterialTheme.colorScheme.surface).clickable {
                    if (antippen != null) antippen(f)
                    else if (s.hatKoordinaten && !s.amLagerort) fokus = f.id + "|" + System.nanoTime()
                }) {
                    if (i > 0) HorizontalDivider(color = P.farben.rand, modifier = Modifier.padding(start = 46.dp))
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = farbe, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(10.dp))
                        if (breit) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontWeight = FontWeight.SemiBold)
                                Text(listOf(f.kennzeichen, if (alleOrte) f.lagerort else "").filter { it.isNotEmpty() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(ortText, color = farbe, modifier = Modifier.weight(1.3f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(s.seit?.let { fmtDatum(it) } ?: "–", modifier = Modifier.width(80.dp))
                            Text(s.fristen.joinToString(", "), modifier = Modifier.width(110.dp))
                        } else {
                            Column(Modifier.weight(1f)) {
                                Text(if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} · ${f.name}", fontWeight = FontWeight.SemiBold)
                                Text(ortText, color = farbe)
                                if (!s.amLagerort) Text("seit ${s.seit?.let { fmtDatum(it) } ?: "–"} · ${s.fristen.joinToString(", ")}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!s.amLagerort) IconButton(onClick = { ortAendern = f }) {
                            Icon(Icons.Filled.EditLocation, "Ort ändern", tint = MaterialTheme.colorScheme.primary)
                        }
                        IconButton(onClick = { mail(listOf(f)) }) { Icon(Icons.Filled.Email, "Per E-Mail senden", tint = MaterialTheme.colorScheme.primary) }
                        IconButton(onClick = { onFahrzeug(f) }) { Icon(Icons.Filled.ChevronRight, "Fristen öffnen") }
                    }
                }
            }
            item {
                Column(Modifier.padding(top = 14.dp)) {
                    Button(onClick = { mail(liste) }, enabled = liste.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Email, null); Text("  Übersicht per E-Mail senden")
                    }
                    TextButton(onClick = { empfaengerDialog = true }) {
                        Text("Empfänger (Zugführer): " + empfaenger.ifEmpty { "nicht festgelegt" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text("Antippen zeigt das Fahrzeug auf der Karte, der Stift ändert den Ort. Mehrere Adressen mit Komma trennen – möglichst die dienstliche Adresse verwenden.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    ortAendern?.let { f -> OrtAendernDialog(f) { ortAendern = null } }

    if (empfaengerDialog) {
        var text by remember { mutableStateOf(empfaenger) }
        AlertDialog(
            onDismissRequest = { empfaengerDialog = false },
            title = { Text("Empfänger") },
            text = {
                OutlinedTextField(text, { text = it }, label = { Text("E-Mail-Adressen der Zugführer") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            },
            confirmButton = {
                TextButton(onClick = {
                    empfaenger = text.trim(); ui.edit().putString("zugfuehrerMail", empfaenger).apply(); empfaengerDialog = false
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton(onClick = { empfaengerDialog = false }) { Text("Abbrechen") } }
        )
    }
}

/** OpenStreetMap-Karte mit einem Pin pro Fahrzeug; fokus = „fahrzeugId|zeit“ */
@Composable
fun StandortKarte(pins: List<Fahrzeug>, fokus: String?, modifier: Modifier) {
    val ctx = LocalContext.current
    remember {
        Configuration.getInstance().load(ctx, ctx.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = ctx.packageName
        true
    }
    var karte by remember { mutableStateOf<MapView?>(null) }
    DisposableEffect(Unit) { onDispose { karte?.onDetach() } }

    AndroidView(
        modifier = modifier,
        factory = { c ->
            MapView(c).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                controller.setZoom(6.0)
                controller.setCenter(GeoPoint(51.2, 10.4))
                karte = this
            }
        },
        update = { m ->
            m.overlays.removeAll { it is Marker }
            val punkte = pins.mapNotNull { f ->
                val s = f.standort
                val lat = s.lat ?: return@mapNotNull null
                val lon = s.lon ?: return@mapNotNull null
                val p = GeoPoint(lat, lon)
                m.overlays.add(Marker(m).apply {
                    position = p
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    title = if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} · ${f.name}"
                    snippet = "${s.ort} · seit ${s.seit?.let { fmtDatum(it) } ?: "–"} · ${s.fristen.joinToString(", ")}"
                })
                f.id to p
            }
            m.invalidate()
            val ziel = fokus?.substringBefore('|')?.let { id -> punkte.firstOrNull { it.first == id }?.second }
            m.post {
                when {
                    ziel != null -> m.controller.animateTo(ziel, 14.0, 600L)
                    punkte.size == 1 -> { m.controller.setZoom(12.0); m.controller.setCenter(punkte[0].second) }
                    punkte.size > 1 -> try {
                        m.zoomToBoundingBox(BoundingBox.fromGeoPointsSafe(punkte.map { it.second }).increaseByScale(1.4f), false, 60)
                    } catch (_: Exception) {}
                }
            }
        }
    )
}
