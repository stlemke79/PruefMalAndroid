package de.lemke.pruefmal

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

// MARK: - Plakette wie beim TÜV: 12 oben, Monate im Uhrzeigersinn, Jahr in der Mitte
// Wird von der App (Compose) und vom Widget (Bitmap) mit derselben Zeichenroutine benutzt.

/** 0 = normal · 1 = fällig (gelb) · 2 = überfällig (rot) */
typealias Monatszustaende = Map<Int, Int>

/** Farben der Plakette (ARGB) – hell = Marine, dunkel = Nachtblau */
data class PlakettenFarben(
    val flaeche: Int, val rand: Int, val ring: Int, val rot: Int, val gelb: Int,
    val text: Int, val textLeise: Int, val aufGelb: Int, val aufRot: Int
) {
    companion object {
        val hell = PlakettenFarben(
            flaeche = 0xFFFFFFFF.toInt(), rand = 0xFFA2B0CB.toInt(), ring = 0xFFD7DFEC.toInt(),
            rot = 0xFFC63F38.toInt(), gelb = 0xFFEDB43A.toInt(), text = 0xFF1B2B4A.toInt(),
            textLeise = 0xFF536079.toInt(), aufGelb = 0xFF3A2A00.toInt(), aufRot = 0xFFFFFFFF.toInt()
        )
        val dunkel = PlakettenFarben(
            flaeche = 0xFF253049.toInt(), rand = 0xFF4A5878.toInt(), ring = 0xFF34405C.toInt(),
            rot = 0xFFFF7A6B.toInt(), gelb = 0xFFF4C04E.toInt(), text = 0xFFEEF1F7.toInt(),
            textLeise = 0xFFA9B3C7.toInt(), aufGelb = 0xFF1B2438.toInt(), aufRot = 0xFF1B2438.toInt()
        )
    }
}

/** Welche Monate auf der Plakette markiert werden – aus den Einträgen der Übersicht (Status wie in der App) */
fun plakettenMonate(liste: List<Eintrag>): Monatszustaende {
    val jetzt = YM.now().index
    val m = mutableMapOf<Int, Int>()
    for (e in liste) {
        val ym = e.monat ?: continue
        if (e.stunden != null) continue
        val z = when (e.status) { Status.UEBERFAELLIG -> 2; Status.FAELLIG -> 1; else -> 0 }
        if (z == 0 || ym.index - jetzt <= -12) continue
        if ((m[ym.month] ?: 0) < z) m[ym.month] = z
    }
    return m
}

fun plakettenText(jahr: Int, monate: Monatszustaende): String {
    val rot = (1..12).filter { monate[it] == 2 }
    val gelb = (1..12).filter { monate[it] == 1 }
    var t = "Plakette $jahr"
    if (rot.isNotEmpty()) t += ", überfällig: Monat " + rot.joinToString(", ")
    if (gelb.isNotEmpty()) t += ", fällig: Monat " + gelb.joinToString(", ")
    return t
}

/** Zeichnet die Plakette in ein Quadrat der Kantenlänge [d] (Android-Canvas) */
fun zeichnePlakette(c: android.graphics.Canvas, d: Float, jahr: Int, monate: Monatszustaende, f: PlakettenFarben, mitName: Boolean) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val mitte = d / 2f
    // Grundfläche + Rand
    p.style = Paint.Style.FILL; p.color = f.flaeche
    c.drawCircle(mitte, mitte, d / 2f - 1f, p)
    p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, d * 0.01f); p.color = f.rand
    c.drawCircle(mitte, mitte, d / 2f - p.strokeWidth, p)
    // 12 Segmente, Mitte von Monat m bei m·30° (12 = oben)
    val r = d * 0.41f
    val breite = d * 0.12f
    val box = RectF(mitte - r, mitte - r, mitte + r, mitte + r)
    p.strokeWidth = breite; p.strokeCap = Paint.Cap.BUTT
    for (m in 1..12) {
        p.color = when (monate[m]) { 2 -> f.rot; 1 -> f.gelb; else -> f.ring }
        c.drawArc(box, m * 30f - 90f - 14f, 28f, false, p)
    }
    // Monatszahlen
    p.style = Paint.Style.FILL
    p.textAlign = Paint.Align.CENTER
    p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    p.textSize = d * 0.068f
    for (m in 1..12) {
        val w = Math.toRadians((m * 30 - 90).toDouble())
        val x = mitte + r * cos(w).toFloat()
        val y = mitte + r * sin(w).toFloat() - (p.descent() + p.ascent()) / 2f
        p.color = when (monate[m]) { 2 -> f.aufRot; 1 -> f.aufGelb; else -> f.textLeise }
        c.drawText("$m", x, y, p)
    }
    // Jahr (+ Name)
    p.color = f.text
    p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    p.textSize = d * (if (mitName) 0.22f else 0.25f)
    val jahrText = "%02d".format(jahr % 100)
    val jahrY = if (mitName) mitte + d * 0.04f else mitte - (p.descent() + p.ascent()) / 2f
    c.drawText(jahrText, mitte, jahrY, p)
    if (mitName) {
        p.color = f.textLeise
        p.textSize = d * 0.055f
        p.letterSpacing = 0.15f
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        c.drawText("PRÜFMAL", mitte, mitte + d * 0.15f, p)
    }
}

/** Plakette als Compose-Ansicht (Farbe passt sich Hell/Dunkel der App an) */
@Composable
fun PlaketteAnsicht(jahr: Int, monate: Monatszustaende, modifier: Modifier = Modifier, mitName: Boolean = true) {
    val dunkel = LokalePalette.current.hintergrund == Color(0xFF1B2438)
    val farben = if (dunkel) PlakettenFarben.dunkel else PlakettenFarben.hell
    val beschreibung = plakettenText(jahr, monate)
    Canvas(modifier.semantics { contentDescription = beschreibung }) {
        drawIntoCanvas { zeichnePlakette(it.nativeCanvas, size.minDimension, jahr, monate, farben, mitName) }
    }
}

/** Kleine Plakette für Listenzeilen: Ring in Statusfarbe, Monat groß, Jahr klein */
@Composable
fun MiniPlakette(monat: YM?, farbe: Color) {
    val ring by animateColorAsState(farbe, label = "miniPlakette")
    Box(Modifier.size(46.dp).border(4.dp, ring, CircleShape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(monat?.let { "%02d".format(it.month) } ?: "–", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 17.sp)
            monat?.let {
                Text("%02d".format(it.year % 100), fontSize = 9.sp, fontWeight = FontWeight.Bold, lineHeight = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
