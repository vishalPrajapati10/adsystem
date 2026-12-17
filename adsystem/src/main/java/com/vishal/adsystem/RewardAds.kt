package com.vishal.adsystem

import android.app.Activity
import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * Rewarded ads: the user watches a video and gets something in return.
 *
 *     RewardAds.load(context, id, { ad -> ready = ad }, { })
 *     RewardAds.show(activity, ad, onRewarded = { giveReward() }, onClosed = { })
 */
object RewardAds {

    fun load(context: Context, unitId: String, onLoaded: (RewardedAd) -> Unit, onFailed: () -> Unit) {
        AdsHost.tracker.onAdEvent("ad_request", "rewarded", unitId)
        RewardedAd.load(context, unitId, AdRequest.Builder().build(), object : RewardedAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedAd) {
                AdsHost.tracker.onAdEvent("ad_loaded", "rewarded", unitId)
                ad.setOnPaidEventListener { v -> AdKit.reportPaid("rewarded", unitId, ad.responseInfo.loadedAdapterResponseInfo?.adSourceName, v) }
                onLoaded(ad)
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                AdsHost.tracker.onAdEvent("ad_failed", "rewarded", unitId, error.code)
                onFailed()
            }
        })
    }

    /** [onRewarded] runs when the user earned the reward (watched enough); [onClosed] always runs at the end, rewarded or not. */
    fun show(activity: Activity, ad: RewardedAd, onRewarded: () -> Unit, onClosed: () -> Unit) {
        AdKit.fullScreenShowing = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdShowedFullScreenContent() {
                AdGate.recordShown(activity, AdFormat.REWARDED)
                AdsHost.tracker.onAdEvent("ad_displayed", "rewarded", ad.adUnitId)
            }
            override fun onAdClicked() { AdCounters.markAdClick() }
            override fun onAdDismissedFullScreenContent() {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_closed", "rewarded", ad.adUnitId)
                onClosed()
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_failed", "rewarded", ad.adUnitId, error.code)
                onClosed()
            }
        }
        ad.show(activity) {
            AdsHost.tracker.onAdEvent("ad_reward_earned", "rewarded", ad.adUnitId)
            onRewarded()
        }
    }

    /** Loads and shows at once following the configured network order; [onFailed] when no ad could be loaded within [timeoutMs]. */
    fun loadAndShow(
        activity: Activity,
        unitId: String = AdRemoteConfig.getInstance().reward.id,
        onRewarded: () -> Unit,
        onClosed: () -> Unit = {},
        onFailed: () -> Unit = {},
        timeoutMs: Long = 8000,
    ) {
        if (!AdGate.allow(activity, AdFormat.REWARDED, "reward")) { onFailed(); return }
        val policy = AdGate.policy()
        val steps = policy.chain(AdFormat.REWARDED)
        fun next(i: Int) {
            if (i >= steps.size || activity.isFinishing || activity.isDestroyed) { onFailed(); return }
            when (steps[i]) {
                "facebook" -> {
                    val metaId = policy.facebookId(AdFormat.REWARDED)
                    if (metaId.isBlank()) next(i + 1)
                    else FacebookAds.showRewarded(activity, metaId, timeoutMs, onRewarded, onClosed) { next(i + 1) }
                }
                "admob" -> {
                    if (unitId.isBlank()) { next(i + 1); return }
                    var done = false
                    val handler = android.os.Handler(android.os.Looper.getMainLooper())
                    val timeout = Runnable { if (!done) { done = true; next(i + 1) } }
                    handler.postDelayed(timeout, timeoutMs)
                    load(activity, unitId, { ad ->
                        if (done || activity.isFinishing || activity.isDestroyed) return@load
                        done = true; handler.removeCallbacks(timeout)
                        show(activity, ad, onRewarded, onClosed)
                    }, {
                        if (!done) { done = true; handler.removeCallbacks(timeout); next(i + 1) }
                    })
                }
                else -> next(i + 1)
            }
        }
        next(0)
    }
}
