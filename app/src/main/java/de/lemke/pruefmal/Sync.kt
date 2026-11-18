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

    private fun kinder(ctx: Context, baum: Uri, elternId: String): List<Kind> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(baum, elternId)
        val spalten = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )
        val res = mutableListOf<Kind>()
        try {
            ctx.contentResolver.query(uri, spalten, null, null, null)?.use { c ->
                while (c.moveToNext()) res += Kind(c.getString(0), c.getString(1) ?: "", if (c.isNull(2)) 0L else c.getLong(2))
            }
        } catch (_: Exception) {}
        return res
    }

    private fun wurzelId(baum: Uri): String = DocumentsContract.getTreeDocumentId(baum)

    private fun findeOderErstelle(ctx: Context, baum: Uri, elternId: String, name: String, mime: String): Uri? {
        kinder(ctx, baum, elternId).firstOrNull { it.name == name }?.let {
            return DocumentsContract.buildDocumentUriUsingTree(baum, it.id)
        }
        return try {
            val eltern = DocumentsContract.buildDocumentUriUsingTree(baum, elternId)
            DocumentsContract.createDocument(ctx.contentResolver, eltern, mime, name)
        } catch (e: Exception) { null }
    }

    private fun fotoOrdnerId(ctx: Context, baum: Uri, erstellen: Boolean): String? {
        val root = wurzelId(baum)
        kinder(ctx, baum, root).firstOrNull { it.name == "Fotos" }?.let { return it.id }
        if (!erstellen) return null
        val u = findeOderErstelle(ctx, baum, root, "Fotos", DocumentsContract.Document.MIME_TYPE_DIR) ?: return null
        return DocumentsContract.getDocumentId(u)
    }

    // MARK: Daten

    fun schreiben(ctx: Context, text: String) {
        val baum = ordner(ctx) ?: return
        try {
            val datei = findeOderErstelle(ctx, baum, wurzelId(baum), DATEINAME, "application/json") ?: return
            ctx.contentResolver.openOutputStream(datei, "wt")?.use { it.write(text.toByteArray()) }
        } catch (_: Exception) {}
    }

    fun lesen(ctx: Context): String? {
        val baum = ordner(ctx) ?: return null
        return try {
            val k = kinder(ctx, baum, wurzelId(baum)).firstOrNull { it.name == DATEINAME } ?: return null
            val uri = DocumentsContract.buildDocumentUriUsingTree(baum, k.id)
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: Exception) { null }
    }

    // MARK: Fotos

    fun fotoHochladen(ctx: Context, id: String) {
        val baum = ordner(ctx) ?: return
        try {
            val ordnerId = fotoOrdnerId(ctx, baum, erstellen = true) ?: return
            val name = "$id.jpg"
            val lokal = Fotos.datei(ctx, id)
            val vorhanden = kinder(ctx, baum, ordnerId).firstOrNull { it.name == name }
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
        val ordnerId = fotoOrdnerId(ctx, baum, erstellen = false) ?: return
        val fremd = kinder(ctx, baum, ordnerId).associateBy { it.name }
        for (id in ids) {
            val k = fremd["$id.jpg"] ?: continue
            val lokal: File = Fotos.datei(ctx, id)
            if (!lokal.exists() || k.geaendert > lokal.lastModified()) {
                try {
                    ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(baum, k.id))?.use { inp ->
                        lokal.outputStream().use { inp.copyTo(it) }
                    }
                    Fotos.cacheLeeren(id)
                } catch (_: Exception) {}
            }
        }
    }

    // MARK: Unterordner (z. B. „Backups“)

    private fun unterordnerId(ctx: Context, baum: Uri, name: String, erstellen: Boolean): String? {
        val root = wurzelId(baum)
        kinder(ctx, baum, root).firstOrNull { it.name == name }?.let { return it.id }
        if (!erstellen) return null
        val u = findeOderErstelle(ctx, baum, root, name, DocumentsContract.Document.MIME_TYPE_DIR) ?: return null
        return DocumentsContract.getDocumentId(u)
    }

    /** Dateien im Unterordner: Name → Uri */
    fun unterordnerDateien(ctx: Context, ordnerName: String): List<Pair<String, Uri>> {
        val baum = ordner(ctx) ?: return emptyList()
        val id = unterordnerId(ctx, baum, ordnerName, false) ?: return emptyList()
        return kinder(ctx, baum, id).map { it.name to DocumentsContract.buildDocumentUriUsingTree(baum, it.id) }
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
