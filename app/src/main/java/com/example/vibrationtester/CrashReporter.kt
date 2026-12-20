package com.example.vibrationtester

import android.content.Context

/**
 * Összeomlás-napló vakon is használható hibakereséshez: ha az app váratlanul
 * leáll, a hiba rövid leírását elmenti, és a következő indításkor a
 * főképernyő tetején kiírja (a TalkBack felolvassa).
 */
object CrashReporter {
    private const val PREFS = "vibration_tester_crash"
    private const val KEY = "last_crash"
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = throwable.stackTrace.take(6).joinToString(" | ") { "${it.fileName}:${it.lineNumber}" }
                val text = "${throwable.javaClass.simpleName}: ${throwable.message}. Hely: $trace"
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text).commit()
            } catch (ignored: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private const val KEY_STEP = "last_step"

    /** Lépés-napló: ha az app hirtelen (kivétel nélkül) leáll, a következő indításkor kiderül, melyik lépésnél. */
    fun breadcrumb(context: Context, step: String) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STEP, step).commit()
        } catch (e: Throwable) {
        }
    }

    fun clearBreadcrumb(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_STEP).commit()
        } catch (e: Throwable) {
        }
    }

    fun consumeBreadcrumb(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = prefs.getString(KEY_STEP, null)
        if (text != null) prefs.edit().remove(KEY_STEP).commit()
        return text
    }

    fun peekCrash(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)

    fun peekBreadcrumb(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_STEP, null)

    /** Visszaadja és törli az előző futás hibáját (ha volt). */
    fun consume(context: Context): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = prefs.getString(KEY, null)
        if (text != null) prefs.edit().remove(KEY).apply()
        return text
    }
}
