package com.vishal.adsystem

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import com.google.android.gms.ads.AdValue

/**
 * Shared part of the ad engine (plain AdMob SDK, no third-party ads library): the "full screen ad is open" flag, the revenue
 * report to the tracker and the splash ad.
 */
object AdKit {
    private val main = Handler(Looper.getMainLooper())

    /** True while any full-screen ad (interstitial, splash, App Open) is on screen: the resume App Open ad must stay away then. */
    @Volatile var fullScreenShowing = false

    /** Revenue of one impression -> tracker. */
    fun reportPaid(format: String, unitId: String, source: String?, v: AdValue) =
        AdsHost.tracker.onAdImpression("AdMob", source ?: "AdMob", format, unitId, v.valueMicros / 1_000_000.0, v.currencyCode)

    // ---------------- splash ad (interstitial or App Open) ----------------

    private var pendingSplashShow: (() -> Unit)? = null

    /** The splash was away while the ad became ready (Home pressed): it shows when the splash is back. */
    fun onSplashResume() {
        pendingSplashShow?.let { pendingSplashShow = null; it() }
    }

    /**
     * Loads the splash ad and shows it once ready, but not before [minMs] since the call (the logo animation plays first).
     * [onDone] runs exactly once: after the ad closed, or at once when it failed or [timeoutMs] passed with no ad.
     */
    fun showSplashAd(activity: Activity, appOpen: Boolean, unitId: String, minMs: Long, timeoutMs: Long, onDone: () -> Unit) {
        var finished = false
        var shown = false
        val started = SystemClock.elapsedRealtime()
        fun finish() { if (!finished) { finished = true; pendingSplashShow = null; onDone() } }
        main.postDelayed({ if (!shown) finish() }, timeoutMs)
        fun present(show: (Activity, () -> Unit) -> Unit) {
            val run = run@{
                if (finished || activity.isFinishing || activity.isDestroyed) { finish(); return@run }
                shown = true
                fullScreenShowing = true
                show(activity) { fullScreenShowing = false; finish() }
            }
            main.postDelayed({
                val resumed = (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true
                if (resumed) run() else pendingSplashShow = { run() }
            }, (minMs - (SystemClock.elapsedRealtime() - started)).coerceAtLeast(0))
        }
        if (appOpen) {
            AppOpenAds.loadForSplash(activity, unitId, { show -> present(show) }, { finish() })
        } else {
            InterstitialAds.load(activity, unitId, { ad -> present { a, closed -> InterstitialAds.show(a, ad) { closed() } } }, { finish() })
        }
    }
}
