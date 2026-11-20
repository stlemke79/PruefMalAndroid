package de.lemke.pruefmal

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream

/** Import aus CSV, Excel (.xlsx) und PrüfMal-PDFs – gleiche Erkennung wie in der iOS-App */
object Import {

    data class Tabelle(val titel: String?, val zeilen: List<List<String>>)

    data class Paket(
        val dateiname: String,
        val istFeuer: Boolean,
        val vorschlagOrt: String?,
        val geraete: List<Geraet>,
        val feuer: List<Feuerloescher>,
        val fahrzeug: Fahrzeug? = null
    )

    sealed class Ergebnis {
        data class Ok(val paket: Paket) : Ergebnis()
        data class Fehler(val text: String) : Ergebnis()
    }

    fun lesen(ctx: Context, uri: Uri): Ergebnis {
        val name = dateiname(ctx, uri)
        val bytes = try {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) { null } ?: return Ergebnis.Fehler("Datei konnte nicht geöffnet werden.")

        val endung = name.substringAfterLast('.', "").lowercase()
        val tabelle = try {
            when {
                endung == "xlsx" || (bytes.size > 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()) -> xlsx(bytes)
                endung == "pdf" || String(bytes, 0, minOf(5, bytes.size), Charsets.ISO_8859_1) == "%PDF-" ->
                    pdf(bytes) ?: return Ergebnis.Fehler(
                        "Dieses PDF stammt nicht aus PrüfMal. Fremde PDFs kann die Android-App nicht auslesen – bitte als Excel (.xlsx) oder CSV importieren."
                    )
                endung == "xls" -> return Ergebnis.Fehler("Alte .xls-Dateien bitte vorher in Excel als .xlsx oder CSV speichern.")
                else -> text(bytes)
            }
        } catch (e: Exception) {
            return Ergebnis.Fehler("Datei konnte nicht gelesen werden.")
        }
        val p = try { auswerten(tabelle, name) } catch (e: Exception) { null }
            ?: return Ergebnis.Fehler(
                "In „$name“ wurde keine passende Tabelle gefunden. Die Datei braucht eine Kopfzeile wie im Export (z. B. MatNr, SerialNr., Equipment-Nr, Materialtext, letztes/nächstes Prf.-Datum)."
            )
        return Ergebnis.Ok(p)
    }

    private fun dateiname(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getString(0)
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Datei"
    }

    // MARK: CSV

    fun text(bytes: ByteArray): Tabelle {
        var s = try {
            val t = String(bytes, Charsets.UTF_8)
            if (t.contains('�')) String(bytes, Charsets.ISO_8859_1) else t
        } catch (e: Exception) { String(bytes, Charsets.ISO_8859_1) }
        if (s.startsWith("﻿")) s = s.substring(1)
        val probe = s.take(2000)
        val trenner = listOf(';', '\t', ',').maxByOrNull { c -> probe.count { it == c } } ?: ';'

        val zeilen = mutableListOf<List<String>>()
        var zeile = mutableListOf<String>()
        val feld = StringBuilder()
        var inAnf = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (inAnf) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { feld.append('"'); i++ } else inAnf = false
                } else feld.append(c)
            } else when (c) {
                '"' -> inAnf = true
                trenner -> { zeile += ohneSchutz(feld.toString()); feld.clear() }
                '\r' -> {}
                '\n' -> { zeile += ohneSchutz(feld.toString()); feld.clear(); zeilen += zeile; zeile = mutableListOf() }
                else -> feld.append(c)
            }
            i++
        }
        if (feld.isNotEmpty() || zeile.isNotEmpty()) { zeile += ohneSchutz(feld.toString()); zeilen += zeile }
        return Tabelle(null, zeilen)
    }

    /** Das ' vor = + - @ (Schutz gegen Formeln im CSV-Export) beim Wiedereinlesen entfernen */
    private fun ohneSchutz(s: String): String =
        if (s.length >= 2 && s[0] == '\'' && s[1] in "=+-@\t\r") s.substring(1) else s

    // MARK: Excel (.xlsx)

    fun xlsx(bytes: ByteArray): Tabelle {
        val dateien = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (e.name == "xl/sharedStrings.xml" || e.name.startsWith("xl/worksheets/sheet")) dateien[e.name] = zip.readBytes()
                e = zip.nextEntry
            }
        }
        val blatt = dateien.keys.filter { it.startsWith("xl/worksheets/sheet") }
            .sortedWith(compareBy({ it.length }, { it })).firstOrNull()?.let { dateien[it] }
            ?: return Tabelle(null, emptyList())
        val texte = dateien["xl/sharedStrings.xml"]?.let { sharedStrings(it) } ?: emptyList()
        return Tabelle(null, blattLesen(blatt, texte))
    }

    private fun sharedStrings(d: ByteArray): List<String> {
        val res = mutableListOf<String>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(d), null)
        var aktuell = StringBuilder()
        var inT = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            val n = p.name?.substringAfter(':')
            when (ev) {
                XmlPullParser.START_TAG -> when (n) { "si" -> aktuell = StringBuilder(); "t" -> inT = true }
                XmlPullParser.TEXT -> if (inT) aktuell.append(p.text)
                XmlPullParser.END_TAG -> when (n) { "t" -> inT = false; "si" -> res += aktuell.toString() }
            }
            ev = p.next()
        }
        return res
    }

    private fun blattLesen(d: ByteArray, texte: List<String>): List<List<String>> {
        val zellen = sortedMapOf<Int, MutableMap<Int, String>>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(d), null)
        var ref = ""
        var typ = ""
        val wert = StringBuilder()
        var lesend = false
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            val n = p.name?.substringAfter(':')
            when (ev) {
                XmlPullParser.START_TAG -> when (n) {
                    "c" -> { ref = p.getAttributeValue(null, "r") ?: ""; typ = p.getAttributeValue(null, "t") ?: ""; wert.clear() }
                    "v", "t" -> lesend = true
                }
                XmlPullParser.TEXT -> if (lesend) wert.append(p.text)
                XmlPullParser.END_TAG -> when (n) {
                    "v", "t" -> lesend = false
                    "c" -> {
                        var text = wert.toString()
                        if (typ == "s") text.toIntOrNull()?.let { i -> if (i < texte.size) text = texte[i] }
                        var spalte = 0
                        var zeile = 0
                        for (ch in ref.uppercase()) {
                            if (ch in 'A'..'Z') spalte = spalte * 26 + (ch - 'A' + 1)
                            else if (ch.isDigit()) zeile = zeile * 10 + (ch - '0')
                        }
                        if (zeile > 0 && spalte > 0) zellen.getOrPut(zeile) { mutableMapOf() }[spalte - 1] = text
                    }
                }
            }
            ev = p.next()
        }
        if (zellen.isEmpty()) return emptyList()
        return (1..zellen.lastKey()).map { z ->
            val r = zellen[z] ?: emptyMap<Int, String>()
            val max = r.keys.maxOrNull() ?: -1
            if (max < 0) emptyList() else (0..max).map { r[it] ?: "" }
        }
    }

    // MARK: PDF – nur PrüfMal-Exporte (eingebettete Tabelle, iOS und Android)

    fun pdf(bytes: ByteArray): Tabelle? {
        val roh = String(bytes, Charsets.ISO_8859_1)
        val kandidaten = mutableListOf(roh)
        // iOS legt die Daten ggf. als UTF-16-Text (hex oder oktal) in den Dokument-Infos ab
        Regex("<FEFF([0-9A-Fa-f\\s]+)>").findAll(roh).forEach { m ->
            val hex = m.groupValues[1].filter { !it.isWhitespace() }
            val b = ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
            kandidaten += String(b, Charsets.UTF_16BE)
        }
        Regex("\\(\\\\376\\\\377((?:[^()\\\\]|\\\\.)*)\\)").findAll(roh).forEach { m ->
            kandidaten += String(unescapen(m.groupValues[1]), Charsets.UTF_16BE)
        }
        for (k in kandidaten) {
            val i = k.indexOf("PRUEFMAL:")
            if (i < 0) continue
            val b64 = k.substring(i + 9).takeWhile { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
            try {
                val json = JSONObject(String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8))
                val zeilen = json.getJSONArray("zeilen")
                val liste = (0 until zeilen.length()).map { r ->
                    val z = zeilen.getJSONArray(r)
                    (0 until z.length()).map { z.optString(it, "") }
                }
                return Tabelle(json.optString("titel", ""), liste)
            } catch (_: Exception) {}
        }
        return null
    }

    private fun unescapen(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                val n = s[i + 1]
                if (n in '0'..'7') {
                    var j = i + 1
                    var v = 0
                    while (j < s.length && j < i + 4 && s[j] in '0'..'7') { v = v * 8 + (s[j] - '0'); j++ }
                    out.write(v); i = j; continue
                }
                out.write(when (n) { 'n' -> 10; 'r' -> 13; 't' -> 9; else -> n.code }); i += 2; continue
            }
            out.write(c.code and 0xFF); i++
        }
        return out.toByteArray()
    }

    // MARK: Tabelle → Einträge

    private val schluessel = listOf("materialtext", "versorg", "matnr", "serial", "equip", "equit", "menge", "letzt",
        "nächst", "naechst", "bemerk", "bezeichnung", "standort", "intervall", "eingesteuert")

    fun istKopf(z: List<String>) = z.count { c -> val l = c.lowercase(); schluessel.any { l.contains(it) } } >= 3

    /** Monat/Jahr aus „04/27“, „4 27“, „04.2027“, „2027-04“, „15.09.26“ oder Excel-Datumszahl */
    fun monat(s: String): YM? {
        val t = s.trim()
        if (t.isEmpty() || t.startsWith("-")) return null
        t.replace(',', '.').toDoubleOrNull()?.let { d ->
            if (d > 20000 && d < 80000) {
                val datum = LocalDate.of(1899, 12, 30).plusDays(d.toLong())
                return YM(datum.year, datum.monthValue)
            }
        }
        val zahlen = Regex("\\d+").findAll(t).mapNotNull { it.value.toIntOrNull() }.toList()
        if (zahlen.size >= 2) {
            var a = zahlen[if (zahlen.size >= 3) 1 else 0]
            var b = zahlen[if (zahlen.size >= 3) 2 else 1]
            if (a > 12 && b <= 12) { val x = a; a = b; b = x }
            if (a !in 1..12) return null
            return YM(if (b < 100) 2000 + b else b, a)
        }
        if (zahlen.size == 1 && zahlen[0] in 190001..209912) return YM(zahlen[0] / 100, (zahlen[0] % 100).coerceIn(1, 12))
        return null
    }

    fun tag(s: String): Long? {
        val z = Regex("\\d+").findAll(s).mapNotNull { it.value.toIntOrNull() }.toList()
        if (z.size < 3 || z[0] !in 1..31 || z[1] !in 1..12) return null
        return try {
            LocalDate.of(if (z[2] < 100) 2000 + z[2] else z[2], z[1], z[0]).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        } catch (e: Exception) { null }
    }

    fun intervall(s: String): Int? {
        val l = s.lowercase()
        val zahl = Regex("\\d+").find(l)?.value?.toIntOrNull()
        return when {
            l.contains("halbj") -> 6
            l.contains("monatlich") -> 1
            l.contains("jahr") -> (zahl ?: 1) * 12
            l.contains("jährlich") || l.contains("jaehrlich") -> 12
            l.contains("monat") && zahl != null -> zahl
            else -> zahl
        }
    }

    /** „15.09.26 abgegeben (Ort)“ in Bemerkungen → Abgabedatum, Ort, Rest */
    private fun abgabe(bem: String): Triple<Long?, String, String> {
        val m = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{2,4})\\s*abgegeben(\\s*\\(([^)]*)\\))?", RegexOption.IGNORE_CASE).find(bem)
            ?: return Triple(null, "", bem)
        val datum = tag(m.value)
        val ort = m.groups[5]?.value ?: ""
        val rest = bem.removeRange(m.range).trim(' ', '–', '-', ',', ';')
        return Triple(datum, ort, rest)
    }

    private fun ortAusDateiname(dateiname: String): String? {
        val teile = dateiname.substringBeforeLast('.').split("_")
        return if (teile.size >= 2 && teile[0].isNotEmpty() && teile[0].length <= 12 &&
            listOf("kal", "feuer").any { teile[1].lowercase().startsWith(it) }) teile[0] else null
    }

    fun auswerten(t: Tabelle, dateiname: String): Paket? {
        val kopfIndex = t.zeilen.indexOfFirst { istKopf(it) }
        if (kopfIndex < 0) return null
        val kopf = t.zeilen[kopfIndex].map { it.lowercase().trim() }
        if (kopf.contains("frist") && kopf.any { it.contains("intervall") }) return fahrzeug(t, kopfIndex, kopf, dateiname)

        var ort: String? = null
        val titelZellen = listOfNotNull(t.titel) + t.zeilen.take(kopfIndex).flatten()
        titelZellen.firstOrNull { it.contains(" - ") }?.let { z ->
            val vorne = z.split(" - ").first().trim()
            if (vorne.isNotEmpty() && vorne.length <= 12) ort = vorne
        }
        if (ort == null) ort = ortAusDateiname(dateiname)

        fun spalte(f: (String) -> Boolean) = kopf.indexOfFirst(f).takeIf { it >= 0 }
        val sMat = spalte { it.contains("versorg") || it.contains("matnr") || it.contains("mat-nr") }
        val sSer = spalte { it.contains("serial") || it == "sn" }
        val sEqu = spalte { it.contains("equip") || it.contains("equit") }
        val sTxt = spalte { it.contains("materialtext") || it.contains("bezeichnung") || it == "text" }
        val sMen = spalte { it.contains("menge") }
        val sME = spalte { it == "me" }
        val sLet = spalte { it.contains("letzt") }
        val sNae = spalte { it.contains("nächst") || it.contains("naechst") }
        val sBem = spalte { it.contains("bemerk") }
        val sOrt = spalte { it.contains("standort") }
        val sNr = spalte { it == "nr" || it.contains("nummer") }

        fun wert(z: List<String>, i: Int?) = if (i == null || i >= z.size) "" else z[i].trim()
        fun datum(z: List<String>, i: Int?): YM? {
            if (i == null) return null
            var s = wert(z, i)
            if (i + 1 < kopf.size && kopf[i + 1].isEmpty() && wert(z, i + 1).isNotEmpty()) s += " " + wert(z, i + 1)
            return monat(s)
        }

        val istFeuer = sOrt != null && sMat == null
        val lagerort = ort ?: ""
        val geraete = mutableListOf<Geraet>()
        val feuer = mutableListOf<Feuerloescher>()

        for (z in t.zeilen.drop(kopfIndex + 1)) {
            if (istKopf(z) || z.all { it.isBlank() }) continue
            if (istFeuer) {
                val f = Feuerloescher(
                    lagerort = lagerort, bezeichnung = wert(z, sTxt), standort = wert(z, sOrt),
                    nummer = wert(z, sNr), letztePruefung = datum(z, sLet), bemerkung = wert(z, sBem)
                )
                if (f.bezeichnung.isEmpty() && f.standort.isEmpty() && f.nummer.isEmpty()) continue
                feuer += f
            } else {
                val (abg, abgOrt, rest) = abgabe(wert(z, sBem))
                val g = Geraet(
                    lagerort = lagerort, versorgNr = wert(z, sMat), serialNr = wert(z, sSer), equipmentNr = wert(z, sEqu),
                    materialtext = wert(z, sTxt), menge = wert(z, sMen).ifEmpty { "1" }, me = wert(z, sME).ifEmpty { "EA" },
                    letztePruefung = datum(z, sLet), naechstePruefung = datum(z, sNae),
                    abgegebenAm = abg, abgabeOrt = abgOrt, bemerkung = rest
                )
                if (g.versorgNr.isEmpty() && g.materialtext.isEmpty() && g.serialNr.isEmpty() && g.equipmentNr.isEmpty()) continue
                geraete += g
            }
        }
        if (geraete.isEmpty() && feuer.isEmpty()) return null
        return Paket(dateiname, istFeuer, ort, geraete, feuer)
    }

    private fun fahrzeug(t: Tabelle, kopfIndex: Int, kopf: List<String>, dateiname: String): Paket? {
        fun spalte(f: (String) -> Boolean) = kopf.indexOfFirst(f).takeIf { it >= 0 }
        fun wert(z: List<String>, i: Int?) = if (i == null || i >= z.size) "" else z[i].trim()
        val sFrist = spalte { it == "frist" }
        val sInt = spalte { it.contains("intervall") }
        val sEin = spalte { it.contains("eingesteuert") }
        val sLet = spalte { it.contains("letzt") }
        val sNae = spalte { it.contains("nächst") || it.contains("naechst") }
        val sSta = spalte { it.contains("status") }

        var ort: String? = null
        var name = ""
        var kennzeichen = ""
        val titel = t.titel?.takeIf { it.contains(" - ") } ?: t.zeilen.take(kopfIndex).flatten().firstOrNull { it.contains(" - ") }
        if (titel != null) {
            val teile = titel.split(" - ").map { it.trim() }
            if (teile.size >= 2) {
                ort = teile[0]
                var n = teile[1]
                val a = n.indexOf('(')
                val e = n.lastIndexOf(')')
                if (a in 0 until e) {
                    kennzeichen = n.substring(a + 1, e).trim()
                    n = n.substring(0, a).trim()
                }
                name = n
            }
        }
        if (name.isEmpty()) {
            val teile = dateiname.substringBeforeLast('.').split("_")
            val f = teile.indexOf("Fristen")
            if (f >= 2) {
                if (ort == null) ort = teile[0]
                name = teile.subList(1, f).joinToString(" ")
            }
        }

        var fz = Fahrzeug(lagerort = ort ?: "", name = name.ifEmpty { "Importiertes Fahrzeug" }, kennzeichen = kennzeichen)
        val inDatei = mutableSetOf<String>()
        for (z in t.zeilen.drop(kopfIndex + 1)) {
            val id = wert(z, sFrist).uppercase()
            if (id.isEmpty() || istKopf(z)) continue
            inDatei += id
            val iv = intervall(wert(z, sInt))
            var fr = fz.fristen.firstOrNull { it.id == id } ?: Frist(id, iv ?: 12)
            val status = wert(z, sSta)
            val abgegeben = status.lowercase().startsWith("abgegeben")
            fr = fr.copy(
                aktiv = true,
                intervall = iv ?: fr.intervall,
                eingesteuertAm = tag(wert(z, sEin)),
                letzte = monat(wert(z, sLet)),
                naechste = monat(wert(z, sNae)),
                abgegebenAm = if (abgegeben) (tag(status) ?: System.currentTimeMillis()) else null,
                abgabeOrt = if (abgegeben) status.substringAfter("–", status.substringAfter(" - ", "")).trim() else ""
            )
            val liste = fz.fristen.toMutableList()
            val i = liste.indexOfFirst { it.id == id }
            if (i >= 0) liste[i] = fr else liste += fr
            fz = fz.copy(fristen = liste)
        }
        if (inDatei.isEmpty()) return null
        fz = fz.copy(fristen = fz.fristen.map { if (it.id in inDatei) it else it.copy(aktiv = false) })
        return Paket(dateiname, false, ort, emptyList(), emptyList(), fz)
    }
}
