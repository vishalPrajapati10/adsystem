package com.vishal.adsystem

import android.app.Activity
import android.view.LayoutInflater
import android.widget.FrameLayout
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

/**
 * Banner ads. Types (the "type" of a screen in ad_config.json): "banner" 320x50, "banner_100" 320x100, "banner_250" 300x250,
 * "banner_adp" adaptive to the screen width, "banner_coll" collapsible.
 */
object BannerAds {

    fun load(
        activity: Activity,
        adUnitConfig: AdUnitConfig,
        frAds: FrameLayout,
        isCollapse: Boolean,
    ) {
        if (!adUnitConfig.isEnable || !AdGate.switchOn(AdFormat.BANNER)) {
            frAds.removeAllViews()
            frAds.visibility = android.view.View.GONE
            return
        }
        val policy = AdGate.policy()
        val steps = policy.chain(AdFormat.BANNER)
        if (steps.isEmpty()) {
            frAds.removeAllViews()
            frAds.visibility = android.view.View.GONE
            return
        }
        val collapse = isCollapse || adUnitConfig.type == "banner_coll"
        ensureShimmer(activity, frAds, adUnitConfig.type, collapse)
        if (!policy.admobFirst(AdFormat.BANNER) || adUnitConfig.id.isBlank()) {
            AdFallback.frame(
                activity, frAds, AdFormat.BANNER, adUnitConfig.type,
                steps = steps,
                onAdMob = { onFail ->
                    if (adUnitConfig.id.isBlank()) onFail()
                    else loadBannerView(activity, adUnitConfig, frAds, collapse, onFallbackFailed = onFail)
                },
            ) {
                hideIfNotLoaded(frAds)
            }
            return
        }
        loadBannerView(activity, adUnitConfig, frAds, collapse)
    }

    private const val BANNER_SHIMMER_TAG = "banner_shimmer"
    private const val LOADED_TAG = "banner_loaded"
    private val FIXED_BANNER_SIZES = mapOf("banner" to AdSize.BANNER, "banner_100" to AdSize.LARGE_BANNER, "banner_250" to AdSize.MEDIUM_RECTANGLE)

    private val pendingRetry = java.util.WeakHashMap<FrameLayout, Runnable>()

    private fun hasLoadedBanner(frAds: FrameLayout): Boolean =
        (0 until frAds.childCount).any { i ->
            val v = frAds.getChildAt(i)
            v.getTag(R.id.fr_banner) == LOADED_TAG || v is AdView || v is com.facebook.ads.AdView
        }

    private fun bannerSize(activity: Activity, frAds: FrameLayout, type: String, collapse: Boolean): AdSize {
        if (!collapse && type in FIXED_BANNER_SIZES) return FIXED_BANNER_SIZES.getValue(type)
        val density = activity.resources.displayMetrics.density
        val widthDp = (frAds.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels) / density
        return AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp.toInt())
    }

    private fun ensureShimmer(activity: Activity, frAds: FrameLayout, type: String, collapse: Boolean) {
        if (hasLoadedBanner(frAds)) return
        if (frAds.findViewWithTag<android.view.View>(BANNER_SHIMMER_TAG) != null) {
            frAds.visibility = android.view.View.VISIBLE
            return
        }
        val density = activity.resources.displayMetrics.density
        val size = bannerSize(activity, frAds, type, collapse)
        val shimmerRes = when {
            size.height >= 200 -> R.layout.ads_layout_shimmer_native_200
            size.height >= 100 -> R.layout.ads_layout_shimmer_native_100
            else -> R.layout.ads_layout_shimmer_native_50
        }
        frAds.removeAllViews()
        val shimmer = LayoutInflater.from(activity).inflate(shimmerRes, frAds, false) as com.facebook.shimmer.ShimmerFrameLayout
        shimmer.tag = BANNER_SHIMMER_TAG
        shimmer.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (size.height * density).toInt())
        frAds.addView(shimmer)
        frAds.visibility = android.view.View.VISIBLE
        shimmer.startShimmer()
    }

    private fun hideIfNotLoaded(frAds: FrameLayout) {
        if (hasLoadedBanner(frAds)) return
        for (i in 0 until frAds.childCount) (frAds.getChildAt(i) as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
        frAds.removeAllViews()
        frAds.visibility = android.view.View.GONE
    }

    private fun loadBannerView(activity: Activity, config: AdUnitConfig, frAds: FrameLayout, collapse: Boolean, attempt: Int = 0, onFallbackFailed: (() -> Unit)? = null) {
        pendingRetry.remove(frAds)?.let { frAds.removeCallbacks(it) }
        observeLifecycle(activity, frAds)
        val size = bannerSize(activity, frAds, config.type, collapse)
        val showing = hasLoadedBanner(frAds)
        ensureShimmer(activity, frAds, config.type, collapse)
        val adView = AdView(activity).apply {
            setAdSize(size)
            adUnitId = config.id
            setOnPaidEventListener { paid -> AdKit.reportPaid("banner", config.id, responseInfo?.loadedAdapterResponseInfo?.adSourceName, paid) }
            adListener = object : AdListener() {
                override fun onAdClicked() { AdCounters.markAdClick() }

                override fun onAdLoaded() {
                    AdsHost.tracker.onAdEvent("ad_loaded", "banner", config.id)
                    setTag(R.id.fr_banner, LOADED_TAG)
                    for (i in frAds.childCount - 1 downTo 0) {
                        val v = frAds.getChildAt(i)
                        if (v === this@apply) continue
                        if (v is AdView) v.destroy()
                        if (v is com.facebook.ads.AdView) v.destroy()
                        (v as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
                        frAds.removeView(v)
                    }
                    frAds.visibility = android.view.View.VISIBLE
                    AdsHost.tracker.onAdEvent("ad_displayed", "banner", config.id)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    AdsHost.tracker.onAdEvent("ad_failed", "banner", config.id, error.code)
                    if (showing) {
                        frAds.removeView(this@apply); destroy()
                        return
                    }
                    if (AdRetry.canRetry(attempt, error.code)) {
                        val retry = Runnable {
                            pendingRetry.remove(frAds)
                            if (frAds.isAttachedToWindow && !activity.isDestroyed && !activity.isFinishing && activity.isNetworkConnected())
                                loadBannerView(activity, config, frAds, collapse, attempt + 1, onFallbackFailed)
                            else hideIfNotLoaded(frAds)
                        }
                        pendingRetry[frAds] = retry
                        frAds.postDelayed(retry, AdRetry.delayMs(attempt))
                    } else if (onFallbackFailed != null) {
                        frAds.removeView(this@apply); destroy()
                        onFallbackFailed()
                    } else {
                        frAds.removeView(this@apply); destroy()
                        AdFallback.frame(activity, frAds, AdFormat.BANNER, config.type) { hideIfNotLoaded(frAds) }
                    }
                }
            }
        }
        frAds.addView(adView, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER_HORIZONTAL))
        frAds.visibility = android.view.View.VISIBLE
        val request = AdRequest.Builder().apply {
            if (collapse) addNetworkExtrasBundle(com.google.ads.mediation.admob.AdMobAdapter::class.java, android.os.Bundle().apply { putString("collapsible", "bottom") })
        }.build()
        AdsHost.tracker.onAdEvent("ad_request", "banner", config.id)
        adView.loadAd(request)
    }

    private const val OBSERVER_TAG = "banner_lifecycle"

    private fun observeLifecycle(activity: Activity, frAds: FrameLayout) {
        if (frAds.getTag(R.id.fr_banner) == OBSERVER_TAG) return
        val owner = activity as? androidx.lifecycle.LifecycleOwner ?: return
        frAds.setTag(R.id.fr_banner, OBSERVER_TAG)
        owner.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            private fun each(f: (AdView) -> Unit) { for (i in 0 until frAds.childCount) (frAds.getChildAt(i) as? AdView)?.let(f) }
            override fun onPause(owner: androidx.lifecycle.LifecycleOwner) = each { it.pause() }
            override fun onResume(owner: androidx.lifecycle.LifecycleOwner) = each { it.resume() }
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) = each { it.destroy() }
        })
    }
}
