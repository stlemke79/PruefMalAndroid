package de.lemke.pruefmal

import android.content.Context
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Excel-Export (.xlsx) ohne Fremdbibliothek – gleiche Gestaltung wie in der iOS-App:
 *  Titel, Stand, fixierte Kopfzeile mit Filter, Zeilen eingefärbt wie im PDF, Querformat auf Seitenbreite. */
object Excel {
    private const val KOPF = 3

    private fun xml(s: String) = buildString {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\n', '\t' -> append(c)
            else -> if (c.code >= 0x20) append(c)
        }
    }

    private fun spalte(i: Int): String {
        var n = i + 1; var s = ""
        while (n > 0) { val r = (n - 1) % 26; s = ('A' + r) + s; n = (n - 1) / 26 }
        return s
    }

    private fun text(ref: String, w: String, stil: Int) =
        "<c r=\"$ref\" s=\"$stil\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${xml(w)}</t></is></c>"

    private fun blatt(t: ExportTabelle): String {
        val n = t.spalten.size
        val letzte = spalte(maxOf(0, n - 1))
        val ende = maxOf(KOPF + t.zeilen.size, KOPF)
        val stand = Formate.text(Formate.lang)
        val z = StringBuilder()
        z.append("<row r=\"1\" ht=\"22\" customHeight=\"1\">").append(text("A1", t.titel, 1)).append("</row>")
        z.append("<row r=\"2\">").append(text("A2", "Stand: $stand · erstellt mit PrüfMal", 8)).append("</row>")
        z.append("<row r=\"$KOPF\" ht=\"20\" customHeight=\"1\">")
        t.spalten.forEachIndexed { i, s -> z.append(text("${spalte(i)}$KOPF", s, 2)) }
        z.append("</row>")
        t.zeilen.forEachIndexed { j, werte ->
            val r = KOPF + 1 + j
            val stil = when (t.status.getOrNull(j)) {
                Status.ABGEGEBEN -> 4
                Status.UEBERFAELLIG -> 5
                Status.FAELLIG -> 6
                else -> 3
            }
            val links = t.links.getOrNull(j) ?: emptyMap()
            z.append("<row r=\"$r\">")
            for (i in 0 until n) {
                val w = werte.getOrNull(i) ?: ""
                val ref = "${spalte(i)}$r"
                val link = links[i]
                // Formel nur für echte Web-Links (https://) – sonst normaler Text
                if (link != null && w.isNotEmpty() && link.startsWith("https://")) {
                    val formel = "HYPERLINK(\"${link.replace("\"", "\"\"")}\",\"${w.replace("\"", "\"\"")}\")"
                    z.append("<c r=\"$ref\" s=\"7\" t=\"str\"><f>${xml(formel)}</f><v>${xml(w)}</v></c>")
                } else z.append(text(ref, w, stil))
            }
            z.append("</row>")
        }
        val cols = StringBuilder("<cols>")
        for (i in 0 until n) {
            val breite = ((t.breiten.getOrNull(i) ?: 60f) / 4.6f).coerceIn(8f, 60f)
            cols.append("<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"${"%.1f".format(Locale.US, breite)}\" customWidth=\"1\"/>")
        }
        cols.append("</cols>")
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>" +
            "<dimension ref=\"A1:$letzte$ende\"/>" +
            "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"$KOPF\" topLeftCell=\"A${KOPF + 1}\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>" +
            "<sheetFormatPr defaultRowHeight=\"15\"/>" + cols + "<sheetData>" + z + "</sheetData>" +
            "<autoFilter ref=\"A$KOPF:$letzte$ende\"/>" +
            "<pageMargins left=\"0.4\" right=\"0.4\" top=\"0.5\" bottom=\"0.5\" header=\"0.3\" footer=\"0.3\"/>" +
            "<pageSetup paperSize=\"9\" orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>" +
            "<headerFooter><oddFooter>&amp;L${xml(t.titel)}&amp;RSeite &amp;P von &amp;N</oddFooter></headerFooter>" +
            "</worksheet>"
    }

    private fun workbook(t: ExportTabelle): String {
        val ende = maxOf(KOPF + t.zeilen.size, KOPF)
        val letzte = spalte(maxOf(0, t.spalten.size - 1))
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets><sheet name=\"Liste\" sheetId=\"1\" r:id=\"rId1\"/></sheets><definedNames>" +
            "<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"0\" hidden=\"1\">Liste!\$A\$$KOPF:\$$letzte\$$ende</definedName>" +
            "<definedName name=\"_xlnm.Print_Titles\" localSheetId=\"0\">Liste!\$$KOPF:\$$KOPF</definedName>" +
            "</definedNames></workbook>"
    }

    private const val CONTENT_TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/><Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/></Types>"
    private const val RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>"
    private const val WORKBOOK_RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>"
    // Stile: 0 Standard · 1 Titel · 2 Kopf · 3 Zeile · 4 abgegeben (gelb) · 5 überfällig (rosa) · 6 fällig · 7 Link · 8 Stand
    private const val STYLES = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><fonts count=\"6\"><font><sz val=\"11\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><b/><sz val=\"14\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><sz val=\"11\"/><color rgb=\"FF8C5B00\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><u/><sz val=\"11\"/><color rgb=\"FF2F5D8C\"/><name val=\"Calibri\"/><family val=\"2\"/></font><font><i/><sz val=\"10\"/><color rgb=\"FF5B6775\"/><name val=\"Calibri\"/><family val=\"2\"/></font></fonts><fills count=\"5\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF2F5D8C\"/><bgColor indexed=\"64\"/></patternFill></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFE8C74F\"/><bgColor indexed=\"64\"/></patternFill></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFF5C7CC\"/><bgColor indexed=\"64\"/></patternFill></fill></fills><borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border><border><left style=\"thin\"><color rgb=\"FFC9D1DA\"/></left><right style=\"thin\"><color rgb=\"FFC9D1DA\"/></right><top style=\"thin\"><color rgb=\"FFC9D1DA\"/></top><bottom style=\"thin\"><color rgb=\"FFC9D1DA\"/></bottom><diagonal/></border></borders><cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs><cellXfs count=\"9\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/><xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/><xf numFmtId=\"0\" fontId=\"2\" fillId=\"2\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf><xf numFmtId=\"49\" fontId=\"0\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf><xf numFmtId=\"49\" fontId=\"0\" fillId=\"3\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf><xf numFmtId=\"49\" fontId=\"0\" fillId=\"4\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFill=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf><xf numFmtId=\"49\" fontId=\"3\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf><xf numFmtId=\"0\" fontId=\"4\" fillId=\"0\" borderId=\"1\" xfId=\"0\" applyFont=\"1\" applyBorder=\"1\" applyAlignment=\"1\"><alignment vertical=\"top\"/></xf><xf numFmtId=\"0\" fontId=\"5\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/></cellXfs><cellStyles count=\"1\"><cellStyle name=\"Standard\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>"

    fun schreiben(f: File, t: ExportTabelle) {
        ZipOutputStream(f.outputStream()).use { zip ->
            for ((name, inhalt) in listOf(
                "[Content_Types].xml" to CONTENT_TYPES, "_rels/.rels" to RELS, "xl/workbook.xml" to workbook(t),
                "xl/_rels/workbook.xml.rels" to WORKBOOK_RELS, "xl/styles.xml" to STYLES, "xl/worksheets/sheet1.xml" to blatt(t)
            )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(inhalt.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }
}
