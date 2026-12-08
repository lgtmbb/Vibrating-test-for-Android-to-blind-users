package com.example.vibrationtester

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Erősség-kalibráció a telefon SAJÁT gyorsulásmérőjével: a rezgés tényleges
 * fizikai hatását méri, nem azt, amit a rendszer jelent.
 *
 * 1. fázis - ERŐSSÉG-PRÓBA: minden rezgés-felhasználási osztállyal (ébresztő,
 *    csengés, értesítés, média, érintés, kisegítő, nincs megadva) és kétféle
 *    "maximum" kéréssel (explicit 255 / DEFAULT_AMPLITUDE) lejátszik egy
 *    folyamatos rezgést, és méri a telefon rezgési energiáját. A
 *    legerősebbet választja. Ez azért kell, mert a rendszer a felhasználó
 *    Rezgés erőssége beállításai (hívás / értesítés / rendszer / média)
 *    szerint skálázza az app rezgését a felhasználási osztály alapján, és a
 *    Samsung-eszközök osztályonként nagyon eltérő erősséget adhatnak.
 * 2. fázis - MÓDSZER: a győztes osztállyal három szinten (15/50/100%)
 *    kipróbálja az amplitúdót és a kitöltési tényezőt, és azt választja,
 *    amelyiknél az energia a szinttel mérhetően nő.
 *
 * Minden hiba elkapott és kiírt (nem omlik össze az app). A mintavétel
 * 200 Hz: ennél gyorsabb kérés (SENSOR_DELAY_FASTEST) Android 12-től
 * HIGH_SAMPLING_RATE_SENSORS engedély nélkül SecurityException-t dob - ez
 * okozta az előző verzió összeomlását.
 */
class IntensityCalibrator(
    context: Context,
    private val vibrator: Vibrator
) {
    data class Result(
        val method: VibrationSettings.IntensityMethod?,
        val usage: VibrationSettings.VibrationUsage?,
        val defaultStyle: Boolean?,
        val report: String
    )

    private data class Probe(val usage: VibrationSettings.VibrationUsage, val defaultStyle: Boolean, val energy: Double)

    private val appContext = context.applicationContext
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val lock = Any()
    private val xs = ArrayList<Float>()
    private val ys = ArrayList<Float>()
    private val zs = ArrayList<Float>()
    private var lastSampleCount = 0

    @Volatile
    private var collecting = false

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (!collecting) return
            synchronized(lock) {
                xs.add(event.values[0])
                ys.add(event.values[1])
                zs.add(event.values[2])
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    suspend fun run(): Result = withContext(Dispatchers.Default) {
        try {
            runInternal()
        } catch (e: Throwable) {
            Result(null, null, null, "A kalibráció hibára futott (${e.javaClass.simpleName}: ${e.message}). Az app nem omlott össze; a beállítások változatlanok.")
        } finally {
            try { sensorManager.unregisterListener(listener) } catch (ignored: Throwable) {}
            try { vibrator.cancel() } catch (ignored: Throwable) {}
        }
    }

    private suspend fun runInternal(): Result {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return Result(null, null, null, "Android 8.0 alatt nincs erősségszabályzás-API, a kalibráció nem értelmezhető.")
        }
        val sensor = accelerometer
            ?: return Result(null, null, null, "Nincs gyorsulásmérő a készüléken, a kalibráció nem végezhető el.")

        CrashReporter.breadcrumb(appContext, "szenzor-regisztráció (200 Hz)")
        try {
            sensorManager.registerListener(listener, sensor, 5000) // 200 Hz
        } catch (e: SecurityException) {
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }

        CrashReporter.breadcrumb(appContext, "alapzaj-mérés")
        delay(300)
        val baseline = measure(0L, 500L)

        // 1. fázis: felhasználási osztály x maximum-kérés
        val probes = ArrayList<Probe>()
        for (usage in VibrationSettings.VibrationUsage.values()) {
            for (defaultStyle in listOf(false, true)) {
                val amp = if (defaultStyle) VibrationEffect.DEFAULT_AMPLITUDE else 255
                CrashReporter.breadcrumb(appContext, "erősség-próba: ${usageName(usage)}, ${if (defaultStyle) "alapértelmezett" else "255"}")
                val e = playAndMeasure(VibrationEffect.createOneShot(700L, amp), usage, 200L, 400L)
                probes.add(Probe(usage, defaultStyle, e))
            }
        }
        val best = probes.maxByOrNull { it.energy }!!
        val sb = StringBuilder()
        sb.append("Alapzaj: ${f(baseline)}. Erősség-próba (rezgési energia, nagyobb = erősebb):\n")
        for (p in probes.sortedByDescending { it.energy }) {
            sb.append("${usageName(p.usage)}, ${if (p.defaultStyle) "alapértelmezett amplitúdó" else "255-ös amplitúdó"}: ${f(p.energy)}\n")
        }
        if (best.energy <= baseline * 1.5 + 0.01) {
            sb.append("A rezgés nem volt mérhető: a telefon feküdjön mozdulatlanul, kemény felületen, és ne legyen kikapcsolva a rezgés a rendszerben.")
            return Result(null, null, null, sb.toString())
        }
        sb.append("Legerősebb: ${usageName(best.usage)}, ${if (best.defaultStyle) "alapértelmezett amplitúdó" else "255-ös amplitúdó"} - ezt állítottam be.\n")

        // 2. fázis: módszer (amplitúdó vs kitöltési tényező) a győztes osztállyal
        CrashReporter.breadcrumb(appContext, "szint-próbák")
        val levels = listOf(0.15f, 0.5f, 1.0f)
        val amp = levels.map { playAndMeasure(amplitudeEffect(it), best.usage, 250L, 500L) }
        val duty = levels.map { playAndMeasure(dutyEffect(it), best.usage, 250L, 500L) }
        val a = score(amp, baseline)
        val d = score(duty, baseline)
        sb.append("Szintek (15/50/100%): amplitúdó ${fmt(a.values)}; kitöltési tényező ${fmt(d.values)}. ")
        val method = when {
            a.ok && (!d.ok || a.separation >= d.separation) -> VibrationSettings.IntensityMethod.AMPLITUDE
            d.ok -> VibrationSettings.IntensityMethod.DUTY_CYCLE
            else -> null
        }
        when (method) {
            VibrationSettings.IntensityMethod.AMPLITUDE -> sb.append("Az amplitúdó mérhetően követi a szintet, ezt választottam.")
            VibrationSettings.IntensityMethod.DUTY_CYCLE -> sb.append("Az amplitúdó nem változtatott mérhetően, a kitöltési tényező igen, ezt választottam.")
            else -> sb.append("Egyik módszer sem okozott mérhető szint-különbséget; a módszer beállítása változatlan.")
        }
        CrashReporter.clearBreadcrumb(appContext)
        return Result(method, best.usage, best.defaultStyle, sb.toString())
    }

    private suspend fun playAndMeasure(effect: VibrationEffect, usage: VibrationSettings.VibrationUsage, startMs: Long, windowMs: Long): Double {
        play(effect, usage)
        val e = measure(startMs, windowMs)
        vibrator.cancel()
        delay(450)
        return e
    }

    private suspend fun measure(startDelayMs: Long, windowMs: Long): Double {
        delay(startDelayMs)
        synchronized(lock) {
            xs.clear(); ys.clear(); zs.clear()
        }
        collecting = true
        delay(windowMs)
        collecting = false
        return energy()
    }

    private fun energy(): Double {
        synchronized(lock) {
            lastSampleCount = xs.size
            if (xs.size < 20) return 0.0
            return sqrt(variance(xs) + variance(ys) + variance(zs))
        }
    }

    private fun variance(l: List<Float>): Double {
        val m = l.average()
        return l.sumOf { (it - m) * (it - m) } / l.size
    }

    @Suppress("DEPRECATION")
    private fun play(effect: VibrationEffect, usage: VibrationSettings.VibrationUsage) {
        val attrs = usage.toAudioAttributes()
        if (attrs != null) vibrator.vibrate(effect, attrs) else vibrator.vibrate(effect)
    }

    private fun amplitudeEffect(level: Float): VibrationEffect =
        VibrationEffect.createOneShot(800L, (level * 255).toInt().coerceIn(1, 255))

    private fun dutyEffect(level: Float): VibrationEffect {
        if (level >= 0.99f) return VibrationEffect.createOneShot(800L, 255)
        val periodMs = 20L
        val onMs = (periodMs * level).toLong().coerceIn(3L, periodMs - 3L)
        val cycles = 40
        val timings = LongArray(cycles * 2) { if (it % 2 == 0) onMs else periodMs - onMs }
        val amps = IntArray(cycles * 2) { if (it % 2 == 0) 255 else 0 }
        return VibrationEffect.createWaveform(timings, amps, -1)
    }

    private class Score(val ok: Boolean, val separation: Double, val values: List<Double>)

    private fun score(raw: List<Double>, baseline: Double): Score {
        val a = raw.map { (it - baseline).coerceAtLeast(0.0) }
        val mono = a[0] < a[1] * 0.95 && a[1] < a[2] * 0.95
        val sep = if (a[2] > 0.0) (a[2] - a[0]) / a[2] else 0.0
        return Score(mono && sep >= 0.3, sep, a)
    }

    private fun f(v: Double) = String.format("%.3f", v)
    private fun fmt(v: List<Double>) = v.joinToString(" / ") { f(it) }

    private fun usageName(u: VibrationSettings.VibrationUsage) = when (u) {
        VibrationSettings.VibrationUsage.ALARM -> "Ébresztő"
        VibrationSettings.VibrationUsage.RINGTONE -> "Csengés / hívás"
        VibrationSettings.VibrationUsage.ACCESSIBILITY -> "Kisegítő lehetőségek"
        VibrationSettings.VibrationUsage.NOTIFICATION -> "Értesítés"
        VibrationSettings.VibrationUsage.TOUCH -> "Érintés-visszajelzés"
        VibrationSettings.VibrationUsage.MEDIA -> "Média"
        VibrationSettings.VibrationUsage.UNKNOWN -> "Nincs megadva"
    }
}
