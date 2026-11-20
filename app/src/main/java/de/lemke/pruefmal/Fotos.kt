package de.lemke.pruefmal

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import java.io.File
import kotlin.concurrent.thread

/** Fotos liegen als JPEG unter files/fotos/<ID>.jpg (gleicher Name wie in der iOS-App) */
object Fotos {
    private val cache = LruCache<String, Bitmap>(60)
    private val ID_MUSTER = Regex("^[A-Za-z0-9-]{1,64}$")

    /** Nur IDs wie <UUID> sind als Dateiname erlaubt (kein „..“, kein „/“) */
    fun gueltigeId(id: String): Boolean = ID_MUSTER.matches(id)

    /** Dateiname zum Eintrag; ungültige Zeichen werden ersetzt, damit kein Pfad außerhalb des Ordners entsteht */
    fun dateiName(id: String): String =
        (if (gueltigeId(id)) id else id.replace(Regex("[^A-Za-z0-9-]"), "_").take(64).ifEmpty { "_" }) + ".jpg"

    fun datei(ctx: Context, id: String): File {
        val ordner = File(ctx.filesDir, "fotos").apply { mkdirs() }
        return File(ordner, dateiName(id))
    }

    fun cacheLeeren(id: String) {
        cache.remove(id)
    }

    /** Vorschau nur aus dem Speicher (ohne Datei zu lesen) – für den ersten Frame */
    fun ausCache(id: String): Bitmap? = cache.get(id)

    /** Bild laden, auf max. Kantenlänge verkleinert */
    fun laden(ctx: Context, id: String, maxKante: Int = 2000): Bitmap? {
        val f = datei(ctx, id)
        if (!f.exists()) return null
        return try {
            val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, opt)
            if (opt.outWidth <= 0 || opt.outHeight <= 0) return null
            var stufe = 1
            while (opt.outWidth / (stufe * 2) >= maxKante || opt.outHeight / (stufe * 2) >= maxKante) stufe *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = stufe })
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    fun vorschau(ctx: Context, id: String): Bitmap? {
        cache.get(id)?.let { return it }
        val roh = laden(ctx, id, 240) ?: return null
        // inSampleSize geht nur in Zweierpotenzen – auf 240 px nachskalieren, damit der Cache klein bleibt
        val f = 240f / maxOf(roh.width, roh.height)
        val b = if (f < 1f) {
            try {
                Bitmap.createScaledBitmap(roh, (roh.width * f).toInt().coerceAtLeast(1), (roh.height * f).toInt().coerceAtLeast(1), true)
                    .also { if (it !== roh) roh.recycle() }
            } catch (e: Exception) { roh }
        } else roh
        cache.put(id, b)
        return b
    }

    /** Foto aus Galerie/Kamera übernehmen (verkleinert, Drehung wird ab Android 9 berücksichtigt) */
    fun speichern(ctx: Context, id: String, quelle: Uri): Boolean {
        return try {
            val bild: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, quelle)) { dec, info, _ ->
                    val s = info.size
                    val f = minOf(1f, 1800f / maxOf(s.width, s.height))
                    dec.setTargetSize((s.width * f).toInt().coerceAtLeast(1), (s.height * f).toInt().coerceAtLeast(1))
                    dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                // Android 8: erst Größe lesen, dann mit inSampleSize dekodieren (kein Vollbild im Speicher)
                val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(quelle)?.use { BitmapFactory.decodeStream(it, null, opt) }
                var stufe = 1
                while (opt.outWidth / (stufe * 2) >= 1800 || opt.outHeight / (stufe * 2) >= 1800) stufe *= 2
                ctx.contentResolver.openInputStream(quelle)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = stufe })
                } ?: return false
            }
            val f = minOf(1f, 1800f / maxOf(bild.width, bild.height))
            val klein = if (f < 1f) Bitmap.createScaledBitmap(bild, (bild.width * f).toInt().coerceAtLeast(1), (bild.height * f).toInt().coerceAtLeast(1), true) else bild
            // erst Temp-Datei, dann umbenennen – ein Fehler beim Schreiben zerstört das alte Foto nicht
            val ziel = datei(ctx, id)
            val tmp = File(ziel.parentFile, ziel.name + ".tmp")
            val ok = tmp.outputStream().use { klein.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            if (!ok || !(tmp.renameTo(ziel) || run { tmp.copyTo(ziel, overwrite = true); tmp.delete(); true })) {
                tmp.delete()
                return false
            }
            cache.remove(id)
            if (Sync.aktiv(ctx)) thread { Sync.fotoHochladen(ctx, id) }
            true
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }

    fun loeschen(ctx: Context, id: String) {
        datei(ctx, id).delete()
        cache.remove(id)
        if (Sync.aktiv(ctx)) thread { Sync.fotoHochladen(ctx, id) }   // entfernt es auch im Ordner
    }
}
