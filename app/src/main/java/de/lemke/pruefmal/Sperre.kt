package de.lemke.pruefmal

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * App-Sperre: entsperren mit Fingerabdruck/Gesicht oder Geräte-PIN/Muster (kein eigenes Passwort).
 * Gesperrt beim Start und wenn die App länger als die eingestellte Zeit im Hintergrund war.
 */
object Sperre {
    var gesperrt by mutableStateOf(false)
        private set
    /** Klartext-Fehler für den Sperrbildschirm (z. B. wenn die Abfrage nicht erscheinen kann) */
    var fehler by mutableStateOf<String?>(null)
        private set
    private var hintergrundSeit: Long? = null
    private var laeuft = false
    private var gestartet = false
    private var pinStarter: ActivityResultLauncher<Intent>? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sicherheit", Context.MODE_PRIVATE)
    fun an(ctx: Context) = prefs(ctx).getBoolean("sperreAn", true)
    fun minuten(ctx: Context) = prefs(ctx).getInt("sperreMinuten", 5)
    fun setzen(ctx: Context, an: Boolean, minuten: Int) {
        prefs(ctx).edit().putBoolean("sperreAn", an).putInt("sperreMinuten", minuten).apply()
        if (!an) gesperrt = false
        (ctx as? Activity)?.let { vorschauSchuetzen(it) }
    }

    /** Hat das Gerät überhaupt eine Bildschirmsperre? Sonst kann nichts geprüft werden. */
    fun geraetGesichert(ctx: Context) =
        (ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

    fun zusammenfassung(ctx: Context) = when {
        !an(ctx) -> "aus"
        !geraetGesichert(ctx) -> "keine Gerätesperre"
        minuten(ctx) == 0 -> "sofort"
        else -> "nach ${minuten(ctx)} Min."
    }

    /** in onCreate aufrufen (vor setContent) */
    fun einrichten(a: ComponentActivity) {
        pinStarter = a.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            laeuft = false
            if (r.resultCode == Activity.RESULT_OK) freigeben()
        }
        if (!gestartet) { gestartet = true; gesperrt = an(a) && geraetGesichert(a) }
        vorschauSchuetzen(a)
    }

    /** App-Umschalter: Vorschaubild ausblenden, solange die Sperre an ist (Screenshots bleiben möglich) */
    private fun vorschauSchuetzen(a: Activity) {
        if (Build.VERSION.SDK_INT >= 33) a.setRecentsScreenshotEnabled(!an(a))
    }

    fun inHintergrund() { if (!laeuft) hintergrundSeit = System.currentTimeMillis() }

    /** in onStart: ggf. sperren und gleich die Abfrage zeigen */
    fun imVordergrund(a: Activity) {
        if (!an(a) || !geraetGesichert(a)) { gesperrt = false; return }
        val seit = hintergrundSeit
        if (seit != null && System.currentTimeMillis() - seit >= minuten(a) * 60_000L) gesperrt = true
        // erst zeigen, wenn das Fenster steht (in onStart direkt würde die Abfrage sofort wieder geschlossen)
        if (gesperrt && !laeuft) a.window.decorView.post { entsperren(a) }
    }

    private fun freigeben() { gesperrt = false; hintergrundSeit = null; fehler = null }

    fun entsperren(a: Activity) {
        if (laeuft || !gesperrt) return
        if (!geraetGesichert(a)) { freigeben(); return }
        laeuft = true
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                BiometricPrompt.Builder(a)
                    .setTitle("PrüfMal entsperren")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build()
                    .authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { laeuft = false; freigeben() }
                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                            laeuft = false
                            // Abbrechen durch den Nutzer ist kein Fehler; alles andere im Klartext zeigen
                            if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && errorCode != BiometricPrompt.BIOMETRIC_ERROR_CANCELED)
                                fehler = errString?.toString() ?: "Entsperren nicht möglich (Fehler $errorCode)"
                        }
                    })
            } else {
                @Suppress("DEPRECATION")
                val i = (a.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
                    .createConfirmDeviceCredentialIntent("PrüfMal entsperren", "Mit Geräte-PIN, Muster oder Fingerabdruck")
                if (i == null) { laeuft = false; freigeben() } else pinStarter?.launch(i) ?: run { laeuft = false }
            }
        } catch (e: Exception) {
            laeuft = false
            fehler = "Die Abfrage konnte nicht geöffnet werden: ${e.message ?: e.javaClass.simpleName}"
            android.util.Log.e("PruefMal", "Sperre", e)
        }
    }
}

@Composable
fun SperrAnsicht(onEntsperren: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(P.farben.hintergrund).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Filled.Lock, null, tint = P.farben.akzent, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("PrüfMal ist gesperrt", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Mit Fingerabdruck, Gesicht oder Geräte-PIN entsperren.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Sperre.fehler?.let { Spacer(Modifier.height(10.dp)); Text(it, color = P.farben.ziegelrot, fontSize = 14.sp) }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onEntsperren, colors = ButtonDefaults.buttonColors(containerColor = P.farben.akzent, contentColor = P.farben.aufAkzent)) {
            Text("Entsperren", fontWeight = FontWeight.SemiBold)
        }
    }
}
