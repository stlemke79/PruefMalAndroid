package de.lemke.pruefmal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * Abgleich über einen frei gewählten Ordner (OneDrive, Google Drive, …).
 * Gleiches Format wie die iOS-App: PruefMal-Daten.json + Unterordner „Fotos“.
 */
object Sync {
    private const val PREFS = "sync"
    private const val KEY = "ordner"
    const val DATEINAME = "PruefMal-Daten.json"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ordner(ctx: Context): Uri? = prefs(ctx).getString(KEY, null)?.let(Uri::parse)
    fun aktiv(ctx: Context): Boolean = ordner(ctx) != null

    fun setzen(ctx: Context, baum: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try { ctx.contentResolver.takePersistableUriPermission(baum, flags) } catch (_: Exception) {}
        prefs(ctx).edit().putString(KEY, baum.toString()).apply()
    }

    fun trennen(ctx: Context) {
        ordner(ctx)?.let { u ->
            try {
                ctx.contentResolver.releasePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
        }
        prefs(ctx).edit().remove(KEY).apply()
    }

    fun ordnerName(ctx: Context): String? {
        val baum = ordner(ctx) ?: return null
        return try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(baum, DocumentsContract.getTreeDocumentId(baum))
            ctx.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: Exception) { null }
    }

    private data class Kind(val id: String, val name: String, val geaendert: Long)

    /** Inhalt eines Ordners; null = Ordner gerade nicht lesbar (nicht dasselbe wie „leer“) */
    private fun kinderOderNull(ctx: Context, baum: Uri, elternId: String): List<Kind>? {
        val spalten = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val res = mutableListOf<Kind>()
        return try {
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(baum, elternId)
            val c = ctx.contentResolver.query(uri, spalten, null, null, null) ?: return null
            c.use {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    res += Kind(id, it.getString(1) ?: "", if (it.isNull(2)) 0L else it.getLong(2))
                }
            }
            res
        } catch (_: Exception) { null }
    }

    private fun kinder(ctx: Context, baum: Uri, elternId: String): List<Kind> = kinderOderNull(ctx, baum, elternId) ?: emptyList()

    private fun wurzelId(baum: Uri): String = DocumentsContract.getTreeDocumentId(baum)

    private fun findeOderErstelle(ctx: Context, baum: Uri, elternId: String, name: String, mime: String): Uri? {
        // Ordner nicht lesbar → nichts anlegen (sonst entstehen Doppel wie „PruefMal-Daten (1).json“)
        val liste = kinderOderNull(ctx, baum, elternId) ?: return null
        liste.firstOrNull { it.name == name }?.let {
            return DocumentsContract.buildDocumentUriUsingTree(baum, it.id)
        }
        return try {
            val eltern = DocumentsContract.buildDocumentUriUsingTree(baum, elternId)
            DocumentsContract.createDocument(ctx.contentResolver, eltern, mime, name)
        } catch (e: Exception) { null }
    }

    private fun fotoOrdnerId(ctx: Context, baum: Uri, erstellen: Boolean): String? {
        val root = wurzelId(baum)
        val liste = kinderOderNull(ctx, baum, root) ?: return null
        liste.firstOrNull { it.name == "Fotos" }?.let { return it.id }
        if (!erstellen) return null
        val u = findeOderErstelle(ctx, baum, root, "Fotos", DocumentsContract.Document.MIME_TYPE_DIR) ?: return null
        return DocumentsContract.getDocumentId(u)
    }

    // MARK: Daten

    /** Ergebnis beim Lesen: fehlt wirklich – oder ist nur gerade nicht lesbar */
    sealed class Gelesen {
        object Fehlt : Gelesen()
        object Fehler : Gelesen()
        data class Text(val text: String) : Gelesen()
    }

    fun lesenGenau(ctx: Context): Gelesen {
        val baum = ordner(ctx) ?: return Gelesen.Fehlt
        return try {
            val liste = kinderOderNull(ctx, baum, wurzelId(baum)) ?: return Gelesen.Fehler
            val k = liste.firstOrNull { it.name == DATEINAME } ?: return Gelesen.Fehlt
            val uri = DocumentsContract.buildDocumentUriUsingTree(baum, k.id)
            ctx.contentResolver.openInputStream(uri)?.use { Gelesen.Text(it.readBytes().toString(Charsets.UTF_8)) } ?: Gelesen.Fehler
        } catch (e: Exception) { Gelesen.Fehler }
    }

    fun schreiben(ctx: Context, text: String) {
        val baum = ordner(ctx) ?: return
        try {
            val datei = findeOderErstelle(ctx, baum, wurzelId(baum), DATEINAME, "application/json") ?: return
            ctx.contentResolver.openOutputStream(datei, "wt")?.use { it.write(text.toByteArray()) }
        } catch (_: Exception) {}
    }

    fun lesen(ctx: Context): String? = (lesenGenau(ctx) as? Gelesen.Text)?.text

    // MARK: Fotos

    fun fotoHochladen(ctx: Context, id: String) {
        val baum = ordner(ctx) ?: return
        if (!Fotos.gueltigeId(id)) return          // nur <UUID>.jpg
        try {
            val ordnerId = fotoOrdnerId(ctx, baum, erstellen = true) ?: return
            val name = "$id.jpg"
            val lokal = Fotos.datei(ctx, id)
            val liste = kinderOderNull(ctx, baum, ordnerId) ?: return
            val vorhanden = liste.firstOrNull { it.name == name }
            if (!lokal.exists()) {
                vorhanden?.let { DocumentsContract.deleteDocument(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(baum, it.id)) }
                return
            }
            val ziel = vorhanden?.let { DocumentsContract.buildDocumentUriUsingTree(baum, it.id) }
                ?: DocumentsContract.createDocument(
                    ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(baum, ordnerId), "image/jpeg", name
                ) ?: return
            ctx.contentResolver.openOutputStream(ziel, "wt")?.use { out -> lokal.inputStream().use { it.copyTo(out) } }
        } catch (_: Exception) {}
    }

    fun alleFotosHochladen(ctx: Context, ids: List<String>) {
        ids.filter { Fotos.datei(ctx, it).exists() }.forEach { fotoHochladen(ctx, it) }
    }

    /** Fehlende oder neuere Fotos aus dem Ordner holen */
    fun fotosHolen(ctx: Context, ids: List<String>) {
        val baum = ordner(ctx) ?: return
        val ordnerId = try { fotoOrdnerId(ctx, baum, erstellen = false) } catch (e: Exception) { null } ?: return
        val fremd = kinder(ctx, baum, ordnerId).associateBy { it.name }
        for (id in ids) {
            if (!Fotos.gueltigeId(id)) continue    // IDs aus fremder Datei: kein Pfad außerhalb von files/fotos
            val k = fremd["$id.jpg"] ?: continue
            val lokal: File = Fotos.datei(ctx, id)
            if (!lokal.exists() || k.geaendert > lokal.lastModified()) {
                // erst in Temp-Datei, dann umbenennen – ein abgebrochener Download zerstört das vorhandene Foto nicht
                val tmp = File(lokal.parentFile, lokal.name + ".tmp")
                try {
                    val ok = ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(baum, k.id))?.use { inp ->
                        tmp.outputStream().use { inp.copyTo(it) }
                        true
                    } ?: false
                    if (ok && tmp.length() > 0 && (tmp.renameTo(lokal) || run { tmp.copyTo(lokal, overwrite = true); true })) Fotos.cacheLeeren(id)
                } catch (_: Exception) {
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    // MARK: Unterordner (z. B. „Backups“)

    private fun unterordnerId(ctx: Context, baum: Uri, name: String, erstellen: Boolean): String? {
        val root = wurzelId(baum)
        val liste = kinderOderNull(ctx, baum, root) ?: return null
        liste.firstOrNull { it.name == name }?.let { return it.id }
        if (!erstellen) return null
        val u = findeOderErstelle(ctx, baum, root, name, DocumentsContract.Document.MIME_TYPE_DIR) ?: return null
        return DocumentsContract.getDocumentId(u)
    }

    /** Dateien im Unterordner: Name → Uri */
    fun unterordnerDateien(ctx: Context, ordnerName: String): List<Pair<String, Uri>> {
        val baum = ordner(ctx) ?: return emptyList()
        return try {
            val id = unterordnerId(ctx, baum, ordnerName, false) ?: return emptyList()
            kinder(ctx, baum, id).map { it.name to DocumentsContract.buildDocumentUriUsingTree(baum, it.id) }
        } catch (e: Exception) { emptyList() }
    }

    fun unterordnerSchreiben(ctx: Context, ordnerName: String, dateiName: String, text: String): Boolean {
        val baum = ordner(ctx) ?: return false
        return try {
            val id = unterordnerId(ctx, baum, ordnerName, true) ?: return false
            val datei = findeOderErstelle(ctx, baum, id, dateiName, "application/json") ?: return false
            ctx.contentResolver.openOutputStream(datei, "wt")?.use { it.write(text.toByteArray()) }
            true
        } catch (e: Exception) { false }
    }

    fun loeschen(ctx: Context, uri: Uri) {
        try { DocumentsContract.deleteDocument(ctx.contentResolver, uri) } catch (_: Exception) {}
    }

    fun textLesen(ctx: Context, uri: Uri): String? =
        try { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } } catch (e: Exception) { null }
}
