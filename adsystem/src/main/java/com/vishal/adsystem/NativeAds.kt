package com.vishal.adsystem

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.VideoOptions
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions

/** A loaded native ad and the layout it is shown in. */
class LoadedNative(
    /** The AdMob ad; null when [fallbackView] (a Facebook or Quiz ad, already filled) is the ad. */
    val ad: NativeAd?,
    val layoutRes: Int,
    val fallbackView: android.view.View? = null,
    private val release: (() -> Unit)? = null,
    val unitId: String = "",
) {
    fun destroy() { ad?.destroy(); release?.invoke() }
}

/** Native ads. The ad is drawn into its layout by populateNativeAdView (AdExtension.kt). */
object NativeAds {

    private val main = Handler(Looper.getMainLooper())

    /**
     * Loads one native ad. A failed load (no fill, network dip, server error) is retried up to [AdRetry.MAX_RETRIES] times with a
     * growing wait before [onFailed] is called, which lifts the fill rate; a wrong request is not retried. [retry] = false: one try only.
     */
    fun load(context: Context, unitId: String, layoutRes: Int, onLoaded: (LoadedNative) -> Unit, onFailed: () -> Unit, retry: Boolean = true) {
        if (!AdGate.switchOn(AdFormat.NATIVE)) { onFailed(); return }
        load(context.applicationContext, unitId, layoutRes, onLoaded, onFailed, if (retry) 0 else AdRetry.MAX_RETRIES)
    }

    private fun load(context: Context, unitId: String, layoutRes: Int, onLoaded: (LoadedNative) -> Unit, onFailed: () -> Unit, attempt: Int) {
        AdsHost.tracker.onAdEvent("ad_request", "native", unitId)
        AdLoader.Builder(context, unitId)
            .forNativeAd { ad ->
                AdsHost.tracker.onAdEvent("ad_loaded", "native", unitId)
                ad.setOnPaidEventListener { v -> AdKit.reportPaid("native", unitId, ad.responseInfo?.loadedAdapterResponseInfo?.adSourceName, v) }
                onLoaded(LoadedNative(ad, layoutRes, unitId = unitId))
            }
            .withAdListener(object : AdListener() {
                override fun onAdClicked() { AdCounters.markAdClick() }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    AdsHost.tracker.onAdEvent("ad_failed", "native", unitId, error.code)
                    if (AdRetry.canRetry(attempt, error.code)) {
                        main.postDelayed({
                            if (context.isNetworkConnected()) load(context, unitId, layoutRes, onLoaded, onFailed, attempt + 1) else onFailed()
                        }, AdRetry.delayMs(attempt))
                    } else onFailed()
                }
            })
            .withNativeAdOptions(
                NativeAdOptions.Builder()
                    .setMediaAspectRatio(NativeAdOptions.NATIVE_MEDIA_ASPECT_RATIO_ANY)
                    .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                    .setVideoOptions(VideoOptions.Builder().setStartMuted(true).build())
                    .build(),
            )
            .build()
            .loadAd(AdRequest.Builder().build())
    }
}
