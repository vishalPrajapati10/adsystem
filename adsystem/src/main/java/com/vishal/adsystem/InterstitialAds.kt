package com.vishal.adsystem

import android.app.Activity
import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback

/** Interstitial ads (full screen). Used by the splash, the onboarding "Get started" and the counted screens. */
object InterstitialAds {

    fun load(context: Context, unitId: String, onLoaded: (InterstitialAd) -> Unit, onFailed: () -> Unit) {
        AdsHost.tracker.onAdEvent("ad_request", "interstitial", unitId)
        InterstitialAd.load(context, unitId, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                AdsHost.tracker.onAdEvent("ad_loaded", "interstitial", unitId)
                ad.setOnPaidEventListener { v -> AdKit.reportPaid("interstitial", unitId, ad.responseInfo.loadedAdapterResponseInfo?.adSourceName, v) }
                onLoaded(ad)
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                AdsHost.tracker.onAdEvent("ad_failed", "interstitial", unitId, error.code)
                onFailed()
            }
        })
    }

    /** Shows [ad]; [onClosed] runs when it is closed or could not be shown, so the flow always goes on. */
    fun show(activity: Activity, ad: InterstitialAd, onClosed: () -> Unit) {
        AdKit.fullScreenShowing = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                AdGate.recordShown(activity, AdFormat.INTERSTITIAL)
                AdsHost.tracker.onAdEvent("ad_displayed", "interstitial", ad.adUnitId)
            }
            override fun onAdClicked() { AdCounters.markAdClick() }
            override fun onAdDismissedFullScreenContent() {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_closed", "interstitial", ad.adUnitId)
                onClosed()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_failed", "interstitial", ad.adUnitId, error.code)
                onClosed()
            }
        }
        ad.show(activity)
    }

    /**
     * One preloaded interstitial. [preload] is safe to call any time (it does nothing while a load runs or a fresh ad waits),
     * a failed load is retried up to 3 times with a growing wait, and an ad older than 55 minutes is dropped (AdMob expires it after an hour).
     */
    class Slot(private val unitId: () -> String) {
        private var ad: InterstitialAd? = null
        private var loadedAt = 0L
        private var loading = false
        private var attempt = 0

        val isReady: Boolean get() = ad != null && android.os.SystemClock.elapsedRealtime() - loadedAt < MAX_AGE_MS

        fun preload(context: Context) {
            val id = unitId()
            if (loading || isReady || id.isBlank() || AdsPolicy.isAdFree(context) || !context.isNetworkConnected()) return
            ad = null
            loading = true
            val app = context.applicationContext
            load(app, id, {
                ad = it; loadedAt = android.os.SystemClock.elapsedRealtime(); loading = false; attempt = 0
            }, {
                loading = false
                if (attempt < MAX_PRELOAD_RETRIES) {
                    val wait = AdRetry.delayMs(attempt)
                    attempt++
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ preload(app) }, wait)
                } else attempt = 0
            })
        }

        /** The ready ad (and empties the slot), or null. */
        fun take(): InterstitialAd? = if (isReady) ad.also { ad = null } else null
    }

    private const val MAX_AGE_MS = 55 * 60_000L
    private const val MAX_PRELOAD_RETRIES = 3
}
