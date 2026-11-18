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

    fun datei(ctx: Context, id: String): File {
        val ordner = File(ctx.filesDir, "fotos").apply { mkdirs() }
        return File(ordner, "$id.jpg")
    }

    fun cacheLeeren(id: String) {
        cache.remove(id)
    }

    /** Bild laden, auf max. Kantenlänge verkleinert */
    fun laden(ctx: Context, id: String, maxKante: Int = 2000): Bitmap? {
        val f = datei(ctx, id)
        if (!f.exists()) return null
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, opt)
        var stufe = 1
        while (opt.outWidth / (stufe * 2) >= maxKante || opt.outHeight / (stufe * 2) >= maxKante) stufe *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = stufe })
    }

    fun vorschau(ctx: Context, id: String): Bitmap? {
        cache.get(id)?.let { return it }
        val b = laden(ctx, id, 240) ?: return null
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
                ctx.contentResolver.openInputStream(quelle)?.use { BitmapFactory.decodeStream(it) } ?: return false
            }
            val f = minOf(1f, 1800f / maxOf(bild.width, bild.height))
            val klein = if (f < 1f) Bitmap.createScaledBitmap(bild, (bild.width * f).toInt(), (bild.height * f).toInt(), true) else bild
            datei(ctx, id).outputStream().use { klein.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            cache.remove(id)
            if (Sync.aktiv(ctx)) thread { Sync.fotoHochladen(ctx, id) }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun loeschen(ctx: Context, id: String) {
        datei(ctx, id).delete()
        cache.remove(id)
        if (Sync.aktiv(ctx)) thread { Sync.fotoHochladen(ctx, id) }   // entfernt es auch im Ordner
    }
}
