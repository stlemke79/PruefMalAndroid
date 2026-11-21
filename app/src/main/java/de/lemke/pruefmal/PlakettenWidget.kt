package de.lemke.pruefmal

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Log
import android.widget.RemoteViews

/** Home-Bildschirm-Widget: Jahres-Plakette, daneben überfällig (rot) und bald fällig (gelb) */
class PlakettenWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { zeichnen(ctx, mgr, it) }
    }

    companion object {
        /** Nach jeder Datenänderung aufrufen (Store) – zeichnet alle Widgets neu */
        fun alleAktualisieren(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, PlakettenWidget::class.java))
                ids.forEach { zeichnen(ctx, mgr, it) }
            } catch (e: Exception) {
                Log.e("PruefMal", "Widget", e)
            }
        }

        private fun zeichnen(ctx: Context, mgr: AppWidgetManager, id: Int) {
            val daten = Store.get(ctx).daten
            val liste = daten.uebersicht(null)
            val ueber = liste.count { it.status == Status.UEBERFAELLIG }
            val bald = liste.count { it.status == Status.FAELLIG }
            val dunkel = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val f = if (dunkel) PlakettenFarben.dunkel else PlakettenFarben.hell

            // Plakette als Bild (gleiche Zeichenroutine wie in der App)
            val px = 360
            val bild = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            zeichnePlakette(Canvas(bild), px.toFloat(), YM.now().year, plakettenMonate(liste), f, mitName = false)

            val rotText = if (dunkel) 0xFFFF8A7C.toInt() else 0xFFB0322A.toInt()
            val gelbText = if (dunkel) 0xFFF4C04E.toInt() else 0xFF8A5F00.toInt()
            val v = RemoteViews(ctx.packageName, R.layout.widget_plakette).apply {
                setInt(R.id.wurzel, "setBackgroundColor", f.flaeche)
                setImageViewBitmap(R.id.plakette, bild)
                setContentDescription(R.id.plakette, plakettenText(YM.now().year, plakettenMonate(liste)))
                setTextViewText(R.id.zahlRot, "$ueber"); setTextColor(R.id.zahlRot, rotText)
                setTextViewText(R.id.zahlGelb, "$bald"); setTextColor(R.id.zahlGelb, gelbText)
                setInt(R.id.balkenRot, "setBackgroundColor", f.rot)
                setInt(R.id.balkenGelb, "setBackgroundColor", f.gelb)
                setTextColor(R.id.textRot, f.textLeise); setTextColor(R.id.textGelb, f.textLeise)
                val oeffnen = PendingIntent.getActivity(
                    ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                setOnClickPendingIntent(R.id.wurzel, oeffnen)
            }
            mgr.updateAppWidget(id, v)
        }
    }
}
