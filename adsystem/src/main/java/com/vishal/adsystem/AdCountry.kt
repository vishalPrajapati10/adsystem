package com.vishal.adsystem

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

/** The user's country for the ad country lists: SIM country, else network country, else the phone's locale. No permission, no network call. */
object AdCountry {
    @Volatile private var cached: String? = null
    @Volatile private var guessAt = 0L
    @Volatile private var guess = ""

    /** The first non-blank code of [sim], [network], [locale], upper case; "" when none is known. */
    fun pick(sim: String?, network: String?, locale: String?): String =
        listOf(sim, network, locale).firstOrNull { !it.isNullOrBlank() }?.trim()?.uppercase(Locale.US).orEmpty()

    fun get(context: Context): String {
        cached?.let { return it }
        if (guess.isNotEmpty() && android.os.SystemClock.elapsedRealtime() - guessAt < 30_000L) return guess
        val tm = runCatching { context.applicationContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager }.getOrNull()
        val sim = runCatching { tm?.simCountryIso }.getOrNull()
        val net = runCatching { tm?.networkCountryIso }.getOrNull()
        val code = pick(sim, net, runCatching { Locale.getDefault().country }.getOrNull())
        if (!sim.isNullOrBlank() || !net.isNullOrBlank()) cached = code
        else { guess = code; guessAt = android.os.SystemClock.elapsedRealtime() }
        return code
    }
}
