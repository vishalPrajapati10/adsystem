package com.vishal.adsystem

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.appopen.AppOpenAd

/**
 * The App Open ad shown when the user comes back to the app. Switched on / off by the ad config (open_resume),
 * never shown on the screens added with [disableWith] or while another full-screen ad is open.
 */
object AppOpenAds {
    private var ad: AppOpenAd? = null
    private var loadedAt = 0L
    private var loading = false
    private var unitId = ""
    private var enabled = false
    private var seenFirstStart = false
    private var started = false
    private val disabledScreens = mutableSetOf<Class<*>>()

    fun start(app: android.app.Application) {
        if (started) return
        started = true
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (!seenFirstStart) { seenFirstStart = true; return }
                tryShow()
            }
        })
    }

    /** Loads the App Open ad of the splash. [onLoaded] gets a function that shows it ([onClosed] runs when it closes); [onFailed] when it did not load. */
    fun loadForSplash(context: Context, unitId: String, onLoaded: (show: (Activity, onClosed: () -> Unit) -> Unit) -> Unit, onFailed: () -> Unit) {
        AdsHost.tracker.onAdEvent("ad_request", "app_open", unitId)
        AppOpenAd.load(context, unitId, AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(ad: AppOpenAd) {
                AdsHost.tracker.onAdEvent("ad_loaded", "app_open", unitId)
                ad.setOnPaidEventListener { v -> AdKit.reportPaid("app_open", unitId, ad.responseInfo.loadedAdapterResponseInfo?.adSourceName, v) }
                onLoaded { activity, closed ->
                    ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdShowedFullScreenContent() {
                            AdGate.recordShown(activity, AdFormat.APP_OPEN)
                            AdsHost.tracker.onAdEvent("ad_displayed", "app_open", unitId)
                        }
                        override fun onAdClicked() { AdCounters.markAdClick() }
                        override fun onAdDismissedFullScreenContent() {
                            AdsHost.tracker.onAdEvent("ad_closed", "app_open", unitId)
                            closed()
                        }
                        override fun onAdFailedToShowFullScreenContent(error: AdError) {
                            AdsHost.tracker.onAdEvent("ad_failed", "app_open", unitId, error.code)
                            closed()
                        }
                    }
                    ad.show(activity)
                }
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                AdsHost.tracker.onAdEvent("ad_failed", "app_open", unitId, error.code)
                onFailed()
            }
        })
    }

    fun setId(id: String) { unitId = id }
    fun disableWith(screen: Class<*>) { disabledScreens += screen }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (on) preload()
    }

    private fun fresh() = ad != null && SystemClock.elapsedRealtime() - loadedAt < 4 * 3600_000L

    private fun preload() {
        if (loading || fresh() || unitId.isBlank() || AdsPolicy.isAdFree(AdsHost.app) || !AdsHost.app.isNetworkConnected()) return
        loading = true
        AdsHost.tracker.onAdEvent("ad_request", "app_open", unitId)
        AppOpenAd.load(AdsHost.app, unitId, AdRequest.Builder().build(), object : AppOpenAd.AppOpenAdLoadCallback() {
            override fun onAdLoaded(loaded: AppOpenAd) {
                AdsHost.tracker.onAdEvent("ad_loaded", "app_open", unitId)
                loading = false
                loaded.setOnPaidEventListener { v -> AdKit.reportPaid("app_open", unitId, loaded.responseInfo.loadedAdapterResponseInfo?.adSourceName, v) }
                ad = loaded
                preloadAttempt = 0
                loadedAt = SystemClock.elapsedRealtime()
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                AdsHost.tracker.onAdEvent("ad_failed", "app_open", unitId, error.code)
                loading = false
                if (preloadAttempt < 2 && AdRetry.worthRetrying(error.code)) {
                    val wait = AdRetry.delayMs(preloadAttempt, 5_000L)
                    preloadAttempt++
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ preload() }, wait)
                } else preloadAttempt = 0
            }
        })
    }

    private var preloadAttempt = 0

    private fun tryShow() {
        val activity = AdsHost.currentActivity ?: return
        if (!enabled || activity.javaClass in disabledScreens) return
        if (!AdGate.allow(activity, AdFormat.APP_OPEN, "resume")) return
        val current = ad
        if (current == null || !fresh()) {
            ad = null
            preload()
            return
        }
        ad = null
        AdKit.fullScreenShowing = true
        current.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                AdGate.recordShown(activity, AdFormat.APP_OPEN)
                AdsHost.tracker.onAdEvent("ad_displayed", "app_open", unitId)
            }
            override fun onAdClicked() { AdCounters.markAdClick() }
            override fun onAdDismissedFullScreenContent() {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_closed", "app_open", unitId)
                preload()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_failed", "app_open", unitId, error.code)
                preload()
            }
        }
        current.show(activity)
    }
}
