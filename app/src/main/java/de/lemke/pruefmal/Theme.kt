package de.lemke.pruefmal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

// Farbgebung wie in Version 1.12 (Erdtöne, Sand-Hintergrund; „In Ordnung“ = Oliv)
private val Hell = Palette(
    akzent = Color(0xFF45662E), ocker = Color(0xFF9A6A12), ziegelrot = Color(0xFFA33A28),
    stahlblau = Color(0xFF3B5E7E), grau = Color(0xFF6E6B60),
    hintergrund = Color(0xFFF0EDE0), karte = Color(0xFFFBF9F2), rand = Color(0x3345662E),
    gruen = Color(0xFF45662E), fuellung = Color(0xFFE2DCC9), aufAkzent = Color.White
)
private val Dunkel = Palette(
    akzent = Color(0xFF94BA61), ocker = Color(0xFFD9A946), ziegelrot = Color(0xFFE07A62),
    stahlblau = Color(0xFF85AACB), grau = Color(0xFFA19E92),
    hintergrund = Color(0xFF181914), karte = Color(0xFF24261E), rand = Color(0x4494BA61),
    gruen = Color(0xFF94BA61), fuellung = Color(0xFF2E3027), aufAkzent = Color(0xFF14200A)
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
        surfaceContainer = p.karte, surfaceContainerHigh = Color(0xFF2E3027), surfaceContainerHighest = Color(0xFF373A2F),
        primaryContainer = Color(0xFF34481F), onPrimaryContainer = Color(0xFFD7E8BE),
        onSurface = Color(0xFFECEBE4), onBackground = Color(0xFFECEBE4), onSurfaceVariant = p.grau
    ) else lightColorScheme(
        primary = p.akzent, onPrimary = p.aufAkzent, secondary = p.ocker, tertiary = p.stahlblau,
        error = p.ziegelrot, background = p.hintergrund, surface = p.karte, surfaceVariant = p.fuellung,
        surfaceContainer = p.karte, surfaceContainerHigh = Color(0xFFF4F1E6), surfaceContainerHighest = Color(0xFFEAE6D8),
        primaryContainer = Color(0xFFD9E6C6), onPrimaryContainer = Color(0xFF1E3010),
        onSurface = Color(0xFF1F2018), onBackground = Color(0xFF1F2018), onSurfaceVariant = p.grau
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
