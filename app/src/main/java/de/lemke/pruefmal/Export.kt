package de.lemke.pruefmal

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

/** Tabelle für CSV/PDF – gleiche Spalten wie in der iOS-App */
data class ExportTabelle(
    val titel: String,
    val dateiname: String,
    val spalten: List<String>,
    val breiten: List<Float>,          // Summe 786 (A4 quer)
    val zeilen: List<List<String>>,
    val status: List<Status>,
    /** Karten-Links je Zeile: Spaltenindex → Link (im PDF als Link-Text, den PDF-Viewer anklickbar machen) */
    val links: List<Map<Int, String>> = emptyList()
)

object Export {

    fun kalmat(ort: String, geraete: List<Geraet>) = ExportTabelle(
        titel = "$ort - Kal.-Mat",
        dateiname = "${ort}_Kal-Mat",
        spalten = listOf("MatNr", "SerialNr.", "Equipment-Nr", "Materialtext", "Menge", "ME", "letztes Prf.-Datum", "nächstes Prf.-Datum", "Bemerkungen"),
        breiten = listOf(68f, 78f, 88f, 210f, 36f, 26f, 56f, 56f, 168f),
        zeilen = geraete.map { g ->
            var bem = g.bemerkung
            g.abgegebenAm?.let { a ->
                val abg = fmtDatum(a) + " abgegeben" + (if (g.abgabeOrt.isEmpty()) "" else " (${g.abgabeOrt})")
                bem = listOf(abg, bem).filter { it.isNotEmpty() }.joinToString(" – ")
            }
            listOf(g.versorgNr, g.serialNr, g.equipmentNr, g.materialtext, g.menge, g.me,
                g.letztePruefung?.short ?: "", g.naechstePruefung?.short ?: "", bem)
        },
        status = geraete.map { it.status }
    )

    fun feuer(ort: String, liste: List<Feuerloescher>): ExportTabelle {
        val s = liste.sortedBy { it.naechstePruefung?.index ?: Int.MAX_VALUE }
        return ExportTabelle(
            titel = "$ort - Feuerlöscher",
            dateiname = "${ort}_Feuerloescher",
            spalten = listOf("Bezeichnung", "Standort", "Nr", "letzte Prüfung", "nächste Prüfung", "Bemerkungen"),
            breiten = listOf(200f, 190f, 90f, 80f, 80f, 146f),
            zeilen = s.map { f ->
                val bem = mutableListOf<String>()
                f.eingesteuertAm?.let { bem += "eingesteuert " + fmtDatum(it) }
                f.abgegebenAm?.let { bem += fmtDatum(it) + " abgegeben" + (if (f.abgabeOrt.isEmpty()) "" else " (${f.abgabeOrt})") }
                if (f.bemerkung.isNotEmpty()) bem += f.bemerkung
                listOf(f.bezeichnung, f.standort, f.nummer, f.letztePruefung?.short ?: "", f.naechstePruefung?.short ?: "", bem.joinToString(" – "))
            },
            status = s.map { it.status }
        )
    }

    fun pruefungen(ort: String, liste: List<Pruefung>): ExportTabelle {
        val s = liste.sortedBy { it.naechstePruefung?.index ?: Int.MAX_VALUE }
        return ExportTabelle(
            titel = "$ort - Sonstige Prüfungen",
            dateiname = "${ort.replace(" ", "_")}_Pruefungen",
            spalten = listOf("Material", "Art der Prüfung", "gültig", "letzte Prüfung", "nächste Prüfung", "Bemerkungen"),
            breiten = listOf(190f, 160f, 80f, 80f, 80f, 196f),
            zeilen = s.map { p ->
                val bem = listOfNotNull(
                    p.eingesteuertAm?.let { "eingesteuert " + fmtDatum(it) },
                    p.abgegebenAm?.let { fmtDatum(it) + " abgegeben" + if (p.abgabeOrt.isEmpty()) "" else " (${p.abgabeOrt})" },
                    p.bemerkung.takeIf { it.isNotEmpty() }
                ).joinToString(" – ")
                listOf(p.bezeichnung, p.art, "${p.intervall} Mon.", p.letztePruefung?.short ?: "", p.naechstePruefung?.short ?: "", bem)
            },
            status = s.map { it.status }
        )
    }

    fun fahrzeug(fz: Fahrzeug): ExportTabelle {
        val aktive = fz.fristen.filter { it.aktiv }
        val zusatz = if (fz.kennzeichen.isEmpty()) "" else " (${fz.kennzeichen})"
        val datei = fz.name.replace(" ", "_").replace("/", "-")
        return ExportTabelle(
            titel = "${fz.lagerort} - ${fz.name}$zusatz - Fristen" + if (fz.betriebsstunden) " (Stand ${stundenText(fz.stundenStand)})" else "",
            dateiname = "${fz.lagerort}_${datei}_Fristen",
            spalten = listOf("Frist", "Intervall", "eingesteuert", "letzte Prüfung", "nächste Prüfung", "Status"),
            breiten = listOf(70f, 120f, 100f, 110f, 110f, 276f),
            zeilen = aktive.map { fr ->
                val st = when (fz.status(fr)) {
                    Status.ABGEGEBEN -> "abgegeben " + (fr.abgegebenAm?.let { fmtDatum(it) } ?: "") + (if (fr.abgabeOrt.isEmpty()) "" else " – ${fr.abgabeOrt}")
                    Status.UEBERFAELLIG -> "überfällig"
                    Status.FAELLIG -> "fällig"
                    Status.OK -> "ok"
                    else -> ""
                }
                if (fz.zaehltStunden(fr)) listOf(fristName(fr.id), fr.stundenIntervall?.let { "alle $it h" } ?: "–", fr.eingesteuertAm?.let { fmtDatum(it) } ?: "",
                    stundenText(fr.letzteStunden), stundenText(fr.naechsteStunden), st)
                else listOf(fristName(fr.id), Frist.intervallText(fr.intervall), fr.eingesteuertAm?.let { fmtDatum(it) } ?: "",
                    fr.letzte?.short ?: "", fr.naechste?.short ?: "", st)
            },
            status = aktive.map { fz.status(it) }
        )
    }

    fun standorte(ort: String, fahrzeuge: List<Fahrzeug>): ExportTabelle {
        val liste = fahrzeuge.sortedWith(compareBy({ it.lagerort }, { it.name }))
        return ExportTabelle(
            titel = "$ort - Fahrzeug-Standorte",
            dateiname = "${ort.replace(" ", "_")}_Standorte",
            spalten = listOf("Fahrzeug", "Kennzeichen", "Lagerort", "Standort", "seit", "Fristen", "Koordinaten"),
            breiten = listOf(130f, 100f, 70f, 200f, 60f, 90f, 136f),
            zeilen = liste.map { f ->
                val s = f.standort
                listOf(f.name, f.kennzeichen, f.lagerort, if (s.amLagerort) "am Lagerort" else s.ort, s.seit?.let { fmtDatum(it) } ?: "",
                    s.fristen.joinToString(", "),
                    if (s.lat != null && s.lon != null) "%.5f, %.5f".format(Locale.US, s.lat, s.lon) else "")
            },
            status = liste.map { if (it.standort.amLagerort) Status.OK else Status.ABGEGEBEN },
            links = liste.map { f ->
                val s = f.standort
                if (!s.amLagerort && s.lat != null && s.lon != null) mapOf(3 to Geo.kartenLink(s.lat, s.lon)) else emptyMap()
            }
        )
    }

    /** Mehrere Fahrzeuge mit allen aktiven Fristen in einer Tabelle */
    fun fahrzeuge(titel: String, liste: List<Fahrzeug>): ExportTabelle {
        val zeilen = mutableListOf<List<String>>()
        val status = mutableListOf<Status>()
        val links = mutableListOf<Map<Int, String>>()
        for (f in liste) {
            val s = f.standort
            val karte = if (!s.amLagerort && s.lat != null && s.lon != null) Geo.kartenLink(s.lat, s.lon) else null
            val name = if (f.kennzeichen.isEmpty()) f.name else "${f.kennzeichen} · ${f.name}"
            f.fristen.filter { it.aktiv }.forEachIndexed { n, fr ->
                val st = when (f.status(fr)) {
                    Status.ABGEGEBEN -> "abgegeben " + (fr.abgegebenAm?.let { fmtDatum(it) } ?: "")
                    Status.UEBERFAELLIG -> "überfällig"
                    Status.FAELLIG -> "fällig"
                    Status.OK -> "ok"
                    else -> ""
                }
                zeilen += listOf(
                    if (n == 0) "$name\n${f.lagerort}" + (if (s.amLagerort) "" else "\nStandort: ${s.ort}") +
                        (if (f.betriebsstunden) "\nStand ${stundenText(f.stundenStand)}" else "") else "",
                    fristName(fr.id), if (f.zaehltStunden(fr)) (fr.stundenIntervall?.let { "alle $it h" } ?: "–") else Frist.intervallText(fr.intervall),
                    fr.eingesteuertAm?.let { fmtDatum(it) } ?: "",
                    if (f.zaehltStunden(fr)) stundenText(fr.letzteStunden) else fr.letzte?.short ?: "",
                    if (f.zaehltStunden(fr)) stundenText(fr.naechsteStunden) else fr.naechste?.short ?: "",
                    st, if (fr.abgegebenAm != null) fr.abgabeOrt else ""
                )
                status += f.status(fr)
                val l = mutableMapOf<Int, String>()
                if (fr.abgegebenAm != null && fr.abgabeLat != null && fr.abgabeLon != null) l[7] = Geo.kartenLink(fr.abgabeLat, fr.abgabeLon)
                else if (n == 0 && karte != null) l[0] = karte
                links += l
            }
        }
        return ExportTabelle(
            titel = titel, dateiname = titel.replace(" ", "_"),
            spalten = listOf("Fahrzeug", "Frist", "Intervall", "eingesteuert", "letzte Prüfung", "nächste Prüfung", "Status", "Abgabe-Ort"),
            breiten = listOf(160f, 45f, 80f, 65f, 65f, 65f, 110f, 196f),
            zeilen = zeilen, status = status, links = links
        )
    }

    fun plan(titel: String, termine: List<Termin>) = ExportTabelle(
        titel = titel,
        dateiname = titel.replace(" ", "_"),
        spalten = listOf("Monat", "Bereich", "Bezeichnung", "Details", "Lagerort"),
        breiten = listOf(70f, 100f, 260f, 256f, 100f),
        zeilen = termine.map { listOf(it.monat.short, it.art.bereich, it.titel, it.detail, it.lagerort) },
        status = termine.map { it.status }
    )

    // MARK: Dateien

    private fun ziel(ctx: Context, roh: String, endung: String): File {
        val name = roh.replace(Regex("[/\\\\:?%*|\"<>]"), "-")
        val datum = Formate.text(Formate.isoTag)
        val ordner = File(ctx.cacheDir, "export").apply { mkdirs() }
        return File(ordner, "${name}_$datum.$endung")
    }

    fun csv(ctx: Context, t: ExportTabelle): File {
        // Formel-Injektion verhindern: Zellen, die mit = + - @ Tab oder CR beginnen, bekommen ein ' davor
        fun q(s: String): String {
            val sicher = if (s.isNotEmpty() && s[0] in "=+-@\t\r") "'$s" else s
            return "\"" + sicher.replace("\"", "\"\"") + "\""
        }
        val zeilen = listOf(t.spalten.joinToString(";") { q(it) }) + t.zeilen.map { z -> z.joinToString(";") { q(it) } }
        val f = ziel(ctx, t.dateiname, "csv")
        f.writeText("\uFEFF" + zeilen.joinToString("\r\n"))
        return f
    }

    fun xlsx(ctx: Context, t: ExportTabelle): File {
        val f = ziel(ctx, t.dateiname, "xlsx")
        Excel.schreiben(f, t)
        return f
    }

    fun pdf(ctx: Context, t: ExportTabelle): File {
        val doc = PdfDocument()
        val breite = 842
        val hoehe = 595
        val rand = 28f
        val schrift = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 7.5f; color = Color.BLACK }
        val fett = TextPaint(schrift).apply { typeface = Typeface.DEFAULT_BOLD }
        val titelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 14f; typeface = Typeface.DEFAULT_BOLD; color = Color.BLACK }
        val linie = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.3f; color = Color.DKGRAY }
        val fuell = Paint().apply { style = Paint.Style.FILL }
        val gelb = Color.rgb(232, 199, 79)
        val rosa = Color.rgb(245, 199, 204)
        val ocker = Color.rgb(178, 115, 0)

        var seitenNr = 0
        var seite: PdfDocument.Page? = null
        var y = 0f

        fun layout(text: String, paint: TextPaint, w: Float): StaticLayout =
            StaticLayout.Builder.obtain(text, 0, text.length, paint, (w - 6f).toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()

        fun zeichne(werte: List<String>, hintergrund: Int?, paint: TextPaint) {
            val c = seite?.canvas ?: return
            val layouts = werte.mapIndexed { i, w -> layout(w, paint, t.breiten.getOrElse(i) { 60f }) }
            val h = (layouts.maxOfOrNull { it.height } ?: 10) + 6f
            var x = rand
            for ((i, l) in layouts.withIndex()) {
                val b = t.breiten.getOrElse(i) { 60f }
                if (hintergrund != null) {
                    fuell.color = hintergrund
                    c.drawRect(x, y, x + b, y + h, fuell)
                }
                c.drawRect(x, y, x + b, y + h, linie)
                c.save()
                c.translate(x + 3f, y + 3f)
                l.draw(c)
                c.restore()
                x += b
            }
            y += h
        }

        fun neueSeite() {
            seite?.let { doc.finishPage(it) }
            seitenNr++
            val neu = doc.startPage(PdfDocument.PageInfo.Builder(breite, hoehe, seitenNr).create())
            seite = neu
            val c = neu.canvas
            c.drawText(t.titel, rand, 36f, titelPaint)
            c.drawText("Stand: " + fmtDatum(System.currentTimeMillis(), true), breite - rand - 90f, 34f, schrift)
            y = 50f
            zeichne(t.spalten, Color.rgb(191, 191, 191), fett)
        }

        neueSeite()
        for ((i, roh) in t.zeilen.withIndex()) {
            val z = roh.mapIndexed { j, w -> t.links.getOrNull(i)?.get(j)?.let { l -> if (w.isEmpty()) w else w + "\n" + l } ?: w }
            val probeHoehe = (z.mapIndexed { j, w -> layout(w, schrift, t.breiten.getOrElse(j) { 60f }).height }.maxOrNull() ?: 10) + 6f
            if (y + probeHoehe > hoehe - rand) neueSeite()
            when (t.status.getOrNull(i)) {
                Status.ABGEGEBEN -> zeichne(z, gelb, schrift)
                Status.UEBERFAELLIG -> zeichne(z, rosa, schrift)
                Status.FAELLIG -> zeichne(z, null, TextPaint(schrift).apply { color = ocker })
                else -> zeichne(z, null, schrift)
            }
        }
        seite?.let { doc.finishPage(it) }

        val f = ziel(ctx, t.dateiname, "pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()

        // Tabelle maschinenlesbar anhängen (PDF-Kommentar) → Import in iOS und Android liest sie exakt
        val json = JSONObject()
            .put("titel", t.titel)
            .put("zeilen", JSONArray((listOf(t.spalten) + t.zeilen).map { JSONArray(it) }))
        val b64 = Base64.encodeToString(json.toString().toByteArray(), Base64.NO_WRAP)
        f.appendText("\n%PRUEFMAL:$b64\n")
        return f
    }

    /** Kalenderdatei für Outlook / Google / jede Kalender-App */
    fun ics(ctx: Context, termine: List<Termin>): File {
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")
        fun falten(z: String): String {
            val teile = mutableListOf<String>()
            val aktuell = StringBuilder()
            for (ch in z) {
                val grenze = if (teile.isEmpty()) 75 else 74
                if ((aktuell.toString() + ch).toByteArray().size > grenze) {
                    teile += aktuell.toString(); aktuell.clear()
                }
                aktuell.append(ch)
            }
            teile += aktuell.toString()
            return teile.joinToString("\r\n ")
        }
        val stempel = Formate.icsUtc.format(Instant.now())
        val z = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//PruefMal//DE", "CALSCALE:GREGORIAN", "METHOD:PUBLISH", "X-WR-CALNAME:PrüfMal")
        for (t in termine) {
            val start = LocalDate.of(t.monat.year, t.monat.month, 1)
            val ende = start.plusDays(1)
            val text = listOf(t.detail, "Fällig ${t.monat.short}", "Lagerort ${t.lagerort}", "Eingetragen von PrüfMal").filter { it.isNotEmpty() }.joinToString("\n")
            z += listOf(
                "BEGIN:VEVENT", "UID:${t.id}@pruefmal", "DTSTAMP:$stempel",
                "DTSTART;VALUE=DATE:%04d%02d%02d".format(start.year, start.monthValue, start.dayOfMonth),
                "DTEND;VALUE=DATE:%04d%02d%02d".format(ende.year, ende.monthValue, ende.dayOfMonth),
                "SUMMARY:" + esc("${t.art.bereich}: ${t.titel} (${t.lagerort})"),
                "DESCRIPTION:" + esc(text),
                "TRANSP:TRANSPARENT", "END:VEVENT"
            )
        }
        z += "END:VCALENDAR"
        val f = ziel(ctx, "PruefMal_Termine", "ics")
        f.writeText(z.joinToString("\r\n") { falten(it) } + "\r\n")
        return f
    }

    fun teilen(ctx: Context, f: File) {
        val mime = when (f.extension) {
            "pdf" -> "application/pdf"
            "csv" -> "text/csv"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ics" -> "text/calendar"
            else -> "*/*"
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.dateien", f)
        val i = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(i, f.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
