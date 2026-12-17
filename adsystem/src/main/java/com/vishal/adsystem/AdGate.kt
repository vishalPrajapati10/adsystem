package com.vishal.adsystem

import android.content.Context
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AdFormat(val key: String, val fullScreen: Boolean) {
    BANNER("banner", false), NATIVE("native", false), INTERSTITIAL("interstitial", true),
    APP_OPEN("app_open", true), REWARDED("rewarded", true), NATIVE_FULL("native_full", true),
}

/** What was shown: this session in memory, the day counts in SharedPreferences (they reset when the date changes). */
object AdCounters {
    private const val FILE = "ads_counters"
    private var sessionFull = 0
    private val lastShown = HashMap<AdFormat, Long>()
    private var lastFullScreenAt = 0L
    private var lastAdClickAt = 0L
    private var fullSeq = 0

    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }
    internal var today: () -> String = { SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()) }

    private fun sp(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun rollDay(context: Context) {
        val p = sp(context)
        val t = today()
        if (p.getString("day", "") != t) p.edit().clear().putString("day", t).apply()
    }

    @Synchronized fun sessionFullScreen(): Int = sessionFull

    /** Goes up by one for every full-screen ad shown: a caller compares it before and after to know if an ad was shown. */
    @Synchronized fun fullScreenSeq(): Int = fullSeq

    /** The app sends the user out itself (share sheet, Play Store, WhatsApp, browser): coming back must not show a resume App Open ad. */
    fun markExternalLeave() = markAdClick()
    @Synchronized fun shownToday(context: Context, f: AdFormat): Int { rollDay(context); return sp(context).getInt("n_${f.key}", 0) }
    @Synchronized fun secondsSince(f: AdFormat): Long = lastShown[f]?.let { (clock() - it) / 1000 } ?: Long.MAX_VALUE
    @Synchronized fun secondsSinceFullScreen(): Long = if (lastFullScreenAt == 0L) Long.MAX_VALUE else (clock() - lastFullScreenAt) / 1000

    /** The user tapped an ad (any format): the app is about to go to the ad page, and its return must not carry an App Open ad. */
    @Synchronized fun markAdClick() { lastAdClickAt = clock() }
    @Synchronized fun secondsSinceAdClick(): Long = if (lastAdClickAt == 0L) Long.MAX_VALUE else (clock() - lastAdClickAt) / 1000

    @Synchronized fun record(context: Context, f: AdFormat) {
        rollDay(context)
        val p = sp(context)
        p.edit().putInt("n_${f.key}", p.getInt("n_${f.key}", 0) + 1).apply()
        lastShown[f] = clock()
        if (f.fullScreen) { sessionFull++; fullSeq++; lastFullScreenAt = clock() }
    }

    @Synchronized internal fun resetForTest() { sessionFull = 0; lastShown.clear(); lastFullScreenAt = 0L }
}

/**
 * The one question before every ad: "may it show now?". Master switch, ad-free, network, format switch, one full-screen ad at a
 * time, session and daily caps, the App Open cooldown. [reason] is the first rule that said no (null = allowed).
 */
object AdGate {

    /** Why [f] must not show now, or null when it may. Pure rules, no logging. */
    fun denyReason(context: Context, f: AdFormat, policy: AdPolicyConfig): String? {
        if (!AdsPolicy.canShow(context)) return "policy"
        if (!policy.countryAllowed(AdCountry.get(context), f)) return "country"
        if (!formatOn(f, policy)) return "disabled"
        if (f.fullScreen && AdKit.fullScreenShowing) return "fullscreen_open"
        if (f.fullScreen && f != AdFormat.REWARDED) {
            if (policy.maxAdsPerSession > 0 && AdCounters.sessionFullScreen() >= policy.maxAdsPerSession) return "session_cap"
        }
        when (f) {
            AdFormat.INTERSTITIAL ->
                if (policy.maxInterstitialPerDay > 0 && AdCounters.shownToday(context, f) >= policy.maxInterstitialPerDay) return "daily_cap"
            AdFormat.APP_OPEN -> {
                if (policy.appOpenMaxPerDay > 0 && AdCounters.shownToday(context, f) >= policy.appOpenMaxPerDay) return "daily_cap"
                if (AdCounters.secondsSince(f) < policy.appOpenCooldownSeconds) return "cooldown"
                if (AdCounters.secondsSinceFullScreen() < AFTER_FULLSCREEN_QUIET_SECONDS) return "after_fullscreen"
                if (AdCounters.secondsSinceAdClick() < AD_CLICK_RETURN_QUIET_SECONDS) return "ad_click_return"
            }
            else -> {}
        }
        return null
    }

    /** Format switch only (config on/off), for the places that must not count caps, e.g. the splash ad. */
    fun switchOn(f: AdFormat, policy: AdPolicyConfig = policy()): Boolean = countryOk(policy, f) && formatOn(f, policy)

    /** The ad country allow / exclude lists, for the places that only ask the switch (splash, banner, native). */
    private fun countryOk(policy: AdPolicyConfig, f: AdFormat): Boolean =
        runCatching { policy.countryAllowed(AdCountry.get(AdsHost.app), f) }.getOrDefault(true)

    private fun formatOn(f: AdFormat, policy: AdPolicyConfig): Boolean = when (f) {
        AdFormat.BANNER -> policy.bannerEnabled
        AdFormat.NATIVE, AdFormat.NATIVE_FULL -> policy.nativeEnabled
        AdFormat.INTERSTITIAL -> policy.interstitialEnabled
        AdFormat.APP_OPEN -> policy.appOpenEnabled
        AdFormat.REWARDED -> policy.rewardedEnabled
    }

    fun policy(): AdPolicyConfig = if (AdRemoteConfig.isInitialized()) AdRemoteConfig.getInstance().policy else AdPolicyConfig()

    /** True when [f] may show at [placement]; a "no" is sent to Analytics as ad_skipped with the reason. */
    fun allow(context: Context, f: AdFormat, placement: String): Boolean {
        val why = denyReason(context, f, policy()) ?: return true
        AdsHost.tracker.onAdEvent("ad_skipped", f.key, placement, why)
        return false
    }

    /** Call when the ad is really on screen: it feeds the caps and the cooldown. */
    fun recordShown(context: Context, f: AdFormat) = AdCounters.record(context, f)

    private const val AFTER_FULLSCREEN_QUIET_SECONDS = 30L
    private const val AD_CLICK_RETURN_QUIET_SECONDS = 180L
}
