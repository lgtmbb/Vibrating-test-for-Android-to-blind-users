package com.example.vibrationtester

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * Kézi, szenzor nélküli erősség-próba: minden rezgés-felhasználási osztályt
 * kétféle "maximum-kéréssel" (255 / alapértelmezett amplitúdó) egy-egy
 * gombra tesz. A gomb lejátssza az 1,5 másodperces rezgést, és el is menti
 * a kombinációt - amelyiket utoljára megnyomtad, az marad beállítva. Így
 * telefononként, a saját ujjaddal kiderül, melyik ad valóban erős rezgést
 * (a Samsung rendszer-szintű skálázása osztályonként eltérhet), és semmi
 * olyat nem használ, ami összeomolhatna (nincs szenzor, nincs háttérszál).
 */
class StrengthTestActivity : AppCompatActivity() {

    private lateinit var settings: VibrationSettings
    private lateinit var vibrator: Vibrator
    private lateinit var lblStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = VibrationSettings(this)
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(Color.parseColor("#121212"))
        }

        column.addView(TextView(this).apply {
            text = "Erősség-próba"
            textSize = 26f
            setTextColor(Color.WHITE)
        })
        column.addView(TextView(this).apply {
            text = "Nyomd meg sorban a gombokat: mindegyik lejátszik egy 1,5 másodperces " +
                "rezgést, és el is menti az adott kombinációt. Amelyiket utoljára megnyomod, " +
                "az marad beállítva a többi módhoz. Válaszd a legerősebbet. Tipp: a telefon " +
                "Beállítások → Hangok és rezgés → Rezgés erőssége csúszkáit is állítsd maximumra, " +
                "mert az Android ezekkel skálázza az alkalmazások rezgését."
            textSize = 14f
            setTextColor(Color.parseColor("#CCCCCC"))
            setPadding(0, dp(8), 0, dp(12))
        })
        lblStatus = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.parseColor("#80FF80"))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, 0, 0, dp(12))
            text = "Jelenleg beállítva: ${usageLabel(settings.vibrationUsage)}, " +
                if (settings.useDefaultAmplitudeAtMax) "alapértelmezett amplitúdó" else "255-ös amplitúdó"
        }
        column.addView(lblStatus)

        var n = 1
        for (usage in VibrationSettings.VibrationUsage.values()) {
            for (defaultStyle in listOf(false, true)) {
                val label = "$n. ${usageLabel(usage)}, " + if (defaultStyle) "alapértelmezett amplitúdó" else "255-ös amplitúdó"
                n++
                column.addView(makeButton(label, dp(70), dp(12)) { playAndSave(usage, defaultStyle, label) })
            }
        }
        column.addView(TextView(this).apply {
            text = "Erősség-szabályzás módszere: minden gomb egy 3 másodperces lépcsőt játszik le " +
                "(100%, 50%, majd 20% erősség, mindegyik 1 másodpercig). Figyeld, hogy hallhatóan, " +
                "érezhetően gyengül-e. Amelyik a legjobban követi a lépcsőt, azt nyomd meg utoljára: " +
                "az lesz beállítva az erősség-szabályzás módszerének minden módhoz."
            textSize = 14f
            setTextColor(Color.parseColor("#CCCCCC"))
            setPadding(0, dp(12), 0, dp(12))
        })
        val ladders = listOf(
            Triple("Amplitúdó lépcső", true, 0),
            Triple("Kitöltési tényező lépcső, 20 ms periódus", false, 20),
            Triple("Kitöltési tényező lépcső, 40 ms periódus", false, 40),
            Triple("Kitöltési tényező lépcső, 80 ms periódus", false, 80)
        )
        for ((label, amplitudeMethod, period) in ladders) {
            column.addView(makeButton(label, dp(70), dp(12)) { playLadder(label, amplitudeMethod, period) })
        }
        column.addView(makeButton("Leállítás", dp(70), dp(12)) {
            try { vibrator.cancel() } catch (e: Throwable) {}
            lblStatus.text = "Leállítva."
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            addView(column)
        })
        title = "Erősség-próba"
    }

    private fun makeButton(text: String, heightPx: Int, bottomMarginPx: Int, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 18f
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(Color.parseColor("#333333"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx).apply {
                bottomMargin = bottomMarginPx
            }
            setOnClickListener { onClick() }
        }

    @Suppress("DEPRECATION")
    private fun playAndSave(usage: VibrationSettings.VibrationUsage, defaultStyle: Boolean, label: String) {
        try {
            vibrator.cancel()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amp = if (defaultStyle) VibrationEffect.DEFAULT_AMPLITUDE else 255
                val effect = VibrationEffect.createOneShot(1500L, amp)
                val attrs = usage.toAudioAttributes()
                if (attrs != null) vibrator.vibrate(effect, attrs) else vibrator.vibrate(effect)
            } else {
                vibrator.vibrate(1500L)
            }
            settings.vibrationUsage = usage
            settings.useDefaultAmplitudeAtMax = defaultStyle
            lblStatus.text = "Lejátszva és beállítva: $label"
        } catch (e: Throwable) {
            lblStatus.text = "Hiba ennél a kombinációnál (${e.javaClass.simpleName}: ${e.message}): $label"
        }
    }

    @Suppress("DEPRECATION")
    private fun playLadder(label: String, amplitudeMethod: Boolean, periodMs: Int) {
        try {
            vibrator.cancel()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                lblStatus.text = "Android 8.0 alatt nincs erősség-szabályzás."
                return
            }
            val timings = ArrayList<Long>()
            val amps = ArrayList<Int>()
            for (level in listOf(1.0f, 0.5f, 0.2f)) {
                if (amplitudeMethod) {
                    timings.add(1000L)
                    amps.add((level * 255).toInt().coerceIn(1, 255))
                } else {
                    val p = periodMs.toLong()
                    val on = (p * level).toLong().coerceIn(4L, p - 4L)
                    val cycles = (1000L / p).toInt()
                    if (level >= 0.99f) {
                        timings.add(1000L); amps.add(255)
                    } else {
                        repeat(cycles) {
                            timings.add(on); amps.add(255)
                            timings.add(p - on); amps.add(0)
                        }
                    }
                }
            }
            val effect = VibrationEffect.createWaveform(timings.toLongArray(), amps.toIntArray(), -1)
            val attrs = settings.vibrationUsage.toAudioAttributes()
            if (attrs != null) vibrator.vibrate(effect, attrs) else vibrator.vibrate(effect)
            if (amplitudeMethod) {
                settings.intensityMethod = VibrationSettings.IntensityMethod.AMPLITUDE
            } else {
                settings.intensityMethod = VibrationSettings.IntensityMethod.DUTY_CYCLE
                settings.dutyPeriodMs = periodMs
            }
            lblStatus.text = "Lejátszva és beállítva: $label"
        } catch (e: Throwable) {
            lblStatus.text = "Hiba (${e.javaClass.simpleName}: ${e.message}): $label"
        }
    }

    override fun onDestroy() {
        try { vibrator.cancel() } catch (e: Throwable) {}
        super.onDestroy()
    }

    private fun usageLabel(u: VibrationSettings.VibrationUsage) = when (u) {
        VibrationSettings.VibrationUsage.ALARM -> "Ébresztő"
        VibrationSettings.VibrationUsage.RINGTONE -> "Csengés / hívás"
        VibrationSettings.VibrationUsage.ACCESSIBILITY -> "Kisegítő lehetőségek"
        VibrationSettings.VibrationUsage.NOTIFICATION -> "Értesítés"
        VibrationSettings.VibrationUsage.TOUCH -> "Érintés-visszajelzés"
        VibrationSettings.VibrationUsage.MEDIA -> "Média"
        VibrationSettings.VibrationUsage.UNKNOWN -> "Nincs megadva"
    }
}
