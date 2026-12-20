package com.example.vibrationtester

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings

/**
 * Hibakereséshez: egyetlen, kimásolható szövegbe gyűjti a telefon valódi
 * rezgés-képességeit és rendszerbeállításait (a Samsung saját, "vib"/"haptic"
 * nevű rendszerbeállításaival együtt), az app aktuális beállításait, a
 * gyorsulásmérő adatait és az utolsó hiba/lépés naplót. Minden szakasz külön
 * védett: egy szakasz hibája nem viszi el a többit.
 */
object DiagnosticsReport {

    fun build(context: Context): String {
        val sb = StringBuilder()
        fun section(title: String, body: () -> Unit) {
            sb.append("== ").append(title).append(" ==\n")
            try {
                body()
            } catch (e: Throwable) {
                sb.append("hiba: ").append(e.javaClass.simpleName).append(": ").append(e.message).append('\n')
            }
        }

        section("Eszköz") {
            val version = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName } catch (e: Throwable) { "?" }
            sb.append("App verzió: $version\n")
            sb.append("Gyártó/modell: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
            sb.append("Android: ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}\n")
            sb.append("Build: ${Build.DISPLAY}\n")
        }

        val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        section("Rezgőmotor") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val ids = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).vibratorIds
                sb.append("Rezgőmotorok száma: ${ids.size}\n")
            }
            val r = VibrationCapabilities.buildReport(vibrator)
            sb.append("hasVibrator: ${r.hasVibrator}\n")
            sb.append("hasAmplitudeControl: ${r.hasAmplitudeControl} (API létezik: ${r.amplitudeControlApiExists})\n")
            sb.append("Előre definiált effektusok API: ${r.predefinedEffectsApiExists}\n")
            r.predefinedEffects.forEach { sb.append("  effektus ${it.id}: ${it.support}\n") }
            sb.append("Primitívek API: ${r.compositionApiExists}\n")
            r.primitives.forEach { sb.append("  primitív ${it.id}: ${it.supported} (megbízható ellenőrzés: ${it.checkReliable})\n") }
            sb.append("Envelope API: ${r.envelopeApiExists}, támogatott: ${r.hasEnvelopeSupport}\n")
            sb.append("Rezonanciafrekvencia: ${r.resonantFrequencyHz}, Q: ${r.qFactor}\n")
        }

        section("App-beállítások") {
            val s = VibrationSettings(context)
            sb.append("Fő erősség: ${s.masterIntensityPercent}%\n")
            sb.append("Intenzitás-módszer: ${s.intensityMethod}, kitöltési periódus: ${s.dutyPeriodMs} ms\n")
            sb.append("Felhasználási osztály: ${s.vibrationUsage}, maximum-kérés alapértelmezett amplitúdóval: ${s.useDefaultAmplitudeAtMax}\n")
            sb.append("Rezgéstípus: ${s.vibrationType}, hossz: ${s.durationMs} ms, szünet: ${s.pauseMs} ms\n")
            sb.append("Képernyőzár utáni folytatás: ${s.keepAliveAfterLock}\n")
        }

        section("Rendszer rezgés-beállítások (név tartalmaz: vib / haptic)") {
            dump(context, Settings.System.CONTENT_URI, "system", sb)
            dump(context, Settings.Secure.CONTENT_URI, "secure", sb)
            dump(context, Settings.Global.CONTENT_URI, "global", sb)
        }

        section("Gyorsulásmérő") {
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val list = sm.getSensorList(Sensor.TYPE_ACCELEROMETER)
            sb.append("Gyorsulásmérők száma: ${list.size}\n")
            list.forEach {
                sb.append("  ${it.name} (${it.vendor}), minDelay=${it.minDelay} us, maxDelay=${it.maxDelay} us, ")
                sb.append("felbontás=${it.resolution}, ébresztő-szenzor=${it.isWakeUpSensor}\n")
            }
        }

        section("Utolsó hiba / lépés") {
            sb.append("Hiba: ${CrashReporter.peekCrash(context) ?: "nincs"}\n")
            sb.append("Utolsó lépés: ${CrashReporter.peekBreadcrumb(context) ?: "nincs"}\n")
        }
        return sb.toString()
    }

    private fun dump(context: Context, uri: Uri, label: String, sb: StringBuilder) {
        try {
            val cursor = context.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)
            if (cursor == null) {
                sb.append("$label: nem listázható\n")
                return
            }
            cursor.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: continue
                    if (name.contains("vib", ignoreCase = true) || name.contains("haptic", ignoreCase = true)) {
                        sb.append("$label $name = ${c.getString(1)}\n")
                    }
                }
            }
        } catch (e: Throwable) {
            sb.append("$label: lekérdezés hiba (${e.javaClass.simpleName})\n")
        }
    }
}
