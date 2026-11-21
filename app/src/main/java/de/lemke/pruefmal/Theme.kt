package de.lemke.pruefmal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Erdton-Palette wie in der iOS-App – im hellen Modus dunkler für gute Lesbarkeit */
data class Palette(
    val akzent: Color,
    val ocker: Color,
    val ziegelrot: Color,
    val stahlblau: Color,
    val grau: Color,
    val hintergrund: Color,
    val karte: Color,
    val rand: Color,
    val gruen: Color,
    val fuellung: Color,
    val aufAkzent: Color
)

// Design 4.0 „Plakette“: hell = Marine, dunkel = Nachtblau (kein Schwarz) – wie die iOS-App
// Feld „stahlblau“ = Abgegeben-Farbe (Violett), „ocker“ = fällig, „ziegelrot“ = überfällig
private val Hell = Palette(
    akzent = Color(0xFF2D4F8F), ocker = Color(0xFF8A5F00), ziegelrot = Color(0xFFB0322A),
    stahlblau = Color(0xFF5B4FA8), grau = Color(0xFF536079),
    hintergrund = Color(0xFFEAEFF7), karte = Color(0xFFFFFFFF), rand = Color(0xFFDCE3EE),
    gruen = Color(0xFF26704C), fuellung = Color(0xFFE1E8F3), aufAkzent = Color.White
)
private val Dunkel = Palette(
    akzent = Color(0xFF8FB0EE), ocker = Color(0xFFF4C04E), ziegelrot = Color(0xFFFF8A7C),
    stahlblau = Color(0xFFB3A8F0), grau = Color(0xFFA9B3C7),
    hintergrund = Color(0xFF1B2438), karte = Color(0xFF253049), rand = Color(0xFF2E3A55),
    gruen = Color(0xFF86D7A1), fuellung = Color(0xFF2C3752), aufAkzent = Color(0xFF10192C)
)

val LokalePalette = staticCompositionLocalOf { Hell }

object P {
    val farben: Palette
        @Composable @ReadOnlyComposable get() = LokalePalette.current
}

@Composable
fun PruefMalTheme(darstellung: String, inhalt: @Composable () -> Unit) {
    val dunkel = when (darstellung) {
        "hell" -> false
        "dunkel" -> true
        else -> isSystemInDarkTheme()
    }
    val p = if (dunkel) Dunkel else Hell
    val schema = if (dunkel) darkColorScheme(
        primary = p.akzent, onPrimary = p.aufAkzent, secondary = p.ocker, tertiary = p.stahlblau,
        error = p.ziegelrot, background = p.hintergrund, surface = p.karte, surfaceVariant = p.fuellung,
        surfaceContainer = p.karte, surfaceContainerHigh = Color(0xFF2C3752), surfaceContainerHighest = Color(0xFF34405C),
        primaryContainer = Color(0xFF2D4F8F), onPrimaryContainer = Color(0xFFDCE6FA),
        onSurface = Color(0xFFEEF1F7), onBackground = Color(0xFFEEF1F7), onSurfaceVariant = p.grau
    ) else lightColorScheme(
        primary = p.akzent, onPrimary = p.aufAkzent, secondary = p.ocker, tertiary = p.stahlblau,
        error = p.ziegelrot, background = p.hintergrund, surface = p.karte, surfaceVariant = p.fuellung,
        surfaceContainer = p.karte, surfaceContainerHigh = Color(0xFFF3F6FB), surfaceContainerHighest = Color(0xFFE1E8F3),
        primaryContainer = Color(0xFFD6E1F5), onPrimaryContainer = Color(0xFF1B2B4A),
        onSurface = Color(0xFF1B2B4A), onBackground = Color(0xFF1B2B4A), onSurfaceVariant = p.grau
    )
    androidx.compose.runtime.CompositionLocalProvider(LokalePalette provides p) {
        MaterialTheme(colorScheme = schema, content = inhalt)
    }
}

@Composable
fun statusFarbe(s: Status): Color = when (s) {
    Status.UEBERFAELLIG -> P.farben.ziegelrot
    Status.FAELLIG -> P.farben.ocker
    Status.OK -> P.farben.gruen
    Status.ABGEGEBEN -> P.farben.stahlblau
    Status.KEIN_DATUM -> P.farben.grau
}

fun statusText(s: Status): String = when (s) {
    Status.UEBERFAELLIG -> "Überfällig"
    Status.FAELLIG -> "Fällig"
    Status.OK -> "In Ordnung"
    Status.ABGEGEBEN -> "Abgegeben"
    Status.KEIN_DATUM -> "Kein Datum"
}

/** Status-Anzeige; bei „Abgegeben“ mit Datum und Ort darunter */
@Composable
fun StatusMitOrt(status: Status, abgegebenAm: Long?, ort: String, modifier: Modifier = Modifier) {
    val f = statusFarbe(status)
    Column(modifier) {
        Text(
            if (status == Status.ABGEGEBEN && abgegebenAm != null) "Abgegeben ${fmtDatum(abgegebenAm)}" else statusText(status),
            color = f, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (status == Status.ABGEGEBEN && ort.isNotEmpty()) {
            Text(ort, color = f.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Farbiger Streifen links an jeder Zeile */
@Composable
fun StatusStreifen(s: Status) {
    Box(Modifier.width(4.dp).fillMaxHeight().background(statusFarbe(s), RoundedCornerShape(2.dp)))
}

/** Kleiner Aktionsknopf (Eingesteuert / Abgegeben), gefüllt wenn gesetzt */
@Composable
fun AktionsKnopf(text: String, gesetzt: Boolean, farbe: Color, onClick: () -> Unit) {
    val form = RoundedCornerShape(50)
    Box(
        Modifier
            .border(BorderStroke(1.dp, farbe.copy(alpha = if (gesetzt) 0.9f else 0.45f)), form)
            .background(if (gesetzt) farbe.copy(alpha = 0.18f) else Color.Transparent, form)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = farbe, fontSize = 13.sp, fontWeight = if (gesetzt) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

/** Übersichtskachel (Zahl + Text), komplette Fläche tippbar */
@Composable
fun Kachel(titel: String, zahl: Int, farbe: Color, gewaehlt: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val form = RoundedCornerShape(14.dp)
    Column(
        modifier
            .background(if (gewaehlt) farbe.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface, form)
            .border(BorderStroke(if (gewaehlt) 1.5.dp else 1.dp, farbe.copy(alpha = if (gewaehlt) 0.8f else 0.35f)), form)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text("$zahl", color = farbe, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(titel, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Karte(modifier: Modifier = Modifier, inhalt: @Composable ColumnScope.() -> Unit) {
    val form = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, form)
            .border(BorderStroke(1.dp, P.farben.rand), form),
        content = inhalt
    )
}


/** Einheitliche Symbole: jeder Bereich hat überall DASSELBE Icon (entspricht iOS „Symbol“) */
object Symbole {
    val kalmat: ImageVector get() = Icons.Filled.Speed
    val fahrzeug: ImageVector get() = Icons.Filled.LocalShipping
    val feuer: ImageVector get() = Icons.Filled.LocalFireDepartment
    val pruefung: ImageVector get() = Icons.Filled.Checklist
    val uebersicht: ImageVector get() = Icons.Filled.CheckBox
    val bestand: ImageVector get() = Icons.Filled.Inventory2
    val standorte: ImageVector get() = Icons.Filled.Place
    val einstellungen: ImageVector get() = Icons.Filled.Tune
}

/** Getönter Plaketten-Hintergrund je Status */
@Composable
fun plaketteFarbe(s: Status): Color {
    val dunkel = LokalePalette.current.hintergrund == Color(0xFF1B2438)
    return when (s) {
        Status.UEBERFAELLIG -> if (dunkel) Color(0xFF4A2A34) else Color(0xFFF8E0DD)
        Status.FAELLIG -> if (dunkel) Color(0xFF433A2C) else Color(0xFFFBEFD2)
        Status.OK -> if (dunkel) Color(0xFF22413A) else Color(0xFFDCEFE4)
        Status.ABGEGEBEN -> if (dunkel) Color(0xFF343056) else Color(0xFFE7E3F6)
        else -> LokalePalette.current.fuellung
    }
}
