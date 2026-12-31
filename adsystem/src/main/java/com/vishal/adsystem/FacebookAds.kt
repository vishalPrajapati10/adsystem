package com.vishal.adsystem

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.facebook.ads.Ad
import com.facebook.ads.AdError
import com.facebook.ads.AdListener
import com.facebook.ads.AdOptionsView
import com.facebook.ads.AdSettings
import com.facebook.ads.AdSize
import com.facebook.ads.AdView
import com.facebook.ads.AudienceNetworkAds
import com.facebook.ads.InterstitialAd
import com.facebook.ads.InterstitialAdListener
import com.facebook.ads.MediaView
import com.facebook.ads.NativeAd
import com.facebook.ads.NativeAdLayout
import com.facebook.ads.NativeAdListener

/**
 * Meta Audience Network, loaded directly (not through AdMob mediation). Used only as a fallback step of the ad chain
 * (ad_priority / ad_fall in the config) and only for a format that has its placement id in "facebook_ids".
 */
object FacebookAds {
    private val main = Handler(Looper.getMainLooper())
    private var initialized = false
    private var initStarted = false
    private val waiting = mutableListOf<() -> Unit>()

    /** Starts initializing the Meta Audience Network SDK once (safe to call from Application.onCreate). */
    fun init(context: Context) = whenReady(context) {}

    /** Runs [block] once the Meta SDK is initialized (the first call starts the initialization). */
    private fun whenReady(context: Context, block: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { whenReady(context, block) }; return }
        if (initialized) { block(); return }
        waiting += block
        if (initStarted) return
        initStarted = true
        try {
            if (AdsHost.isDebug) {
                AdSettings.setTestMode(true)
            }
            AudienceNetworkAds.buildInitSettings(context.applicationContext).withInitListener {
                main.post { flushWaiting() }
            }.initialize()
            main.postDelayed({ if (!initialized) flushWaiting() }, INIT_WAIT_MS)
        } catch (e: Exception) {
            AdsHost.tracker.onNonFatal("Meta Audience Network init failed", e)
            main.post { flushWaiting() }
        }
    }

    private const val INIT_WAIT_MS = 6_000L

    private fun flushWaiting() { initialized = true; waiting.toList().also { waiting.clear() }.forEach { it() } }

    private fun alive(a: Activity) = !a.isFinishing && !a.isDestroyed

    private fun logFailed(format: String, placementId: String, error: AdError) {
        if (AdsHost.isDebug) android.util.Log.w("FacebookAds", "$format failed ($placementId): ${error.errorCode} - ${error.errorMessage}")
        AdsHost.tracker.onAdEvent("ad_failed", format, placementId, error.errorCode)
    }

    // ---------------- full screen (interstitial; also stands in for App Open and the full native) ----------------

    fun showInterstitial(activity: Activity, format: AdFormat, placementId: String, waitMs: Long, onResult: (Boolean) -> Unit) {
        var finished = false
        var displayed = false
        var ad: InterstitialAd? = null
        fun end(shown: Boolean) { if (!finished) { finished = true; onResult(shown) } }
        val timeout = Runnable { if (!displayed) { ad?.destroy(); end(false) } }
        main.postDelayed(timeout, waitMs)
        whenReady(activity) {
            if (finished) return@whenReady
            AdsHost.tracker.onAdEvent("ad_request", "fb_interstitial", placementId)
            val interstitial = InterstitialAd(activity.applicationContext, placementId)
            ad = interstitial
            val listener = object : InterstitialAdListener {
                override fun onAdLoaded(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_loaded", "fb_interstitial", placementId)
                    if (finished || !alive(activity) || AdKit.fullScreenShowing || !interstitial.isAdLoaded) { interstitial.destroy(); end(false); return }
                    main.removeCallbacks(timeout)
                    displayed = true
                    AdKit.fullScreenShowing = true
                    if (interstitial.show()) AdGate.recordShown(activity, format)
                    else { AdKit.fullScreenShowing = false; interstitial.destroy(); end(false) }
                }
                override fun onInterstitialDisplayed(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_displayed", "fb_interstitial", placementId)
                }
                override fun onInterstitialDismissed(a: Ad) {
                    AdKit.fullScreenShowing = false
                    AdsHost.tracker.onAdEvent("ad_closed", "fb_interstitial", placementId)
                    interstitial.destroy()
                    end(true)
                }
                override fun onError(a: Ad, error: AdError) {
                    logFailed("fb_interstitial", placementId, error)
                    main.removeCallbacks(timeout)
                    AdKit.fullScreenShowing = if (displayed) false else AdKit.fullScreenShowing
                    interstitial.destroy(); end(displayed)
                }
                override fun onAdClicked(a: Ad) { AdCounters.markAdClick() }
                override fun onLoggingImpression(a: Ad) {}
            }
            interstitial.loadAd(interstitial.buildLoadAdConfig().withAdListener(listener).build())
        }
    }

    // ---------------- preloaded interstitial (for the click / onboarding interstitial, which must not wait) ----------------

    private const val SLOT_MAX_AGE_MS = 50 * 60_000L
    private var slotAd: InterstitialAd? = null
    private var slotLoading = false
    private var slotAt = 0L
    private var slotClosed: (() -> Unit)? = null

    private fun slotReady() = slotAd?.let { it.isAdLoaded && !it.isAdInvalidated && android.os.SystemClock.elapsedRealtime() - slotAt < SLOT_MAX_AGE_MS } == true

    fun preloadInterstitial(context: Context, placementId: String) {
        if (placementId.isBlank() || slotLoading || slotReady() || AdKit.fullScreenShowing) return
        slotLoading = true
        val app = context.applicationContext
        whenReady(app) {
            AdsHost.tracker.onAdEvent("ad_request", "fb_interstitial", placementId)
            val ad = InterstitialAd(app, placementId)
            ad.loadAd(ad.buildLoadAdConfig().withAdListener(object : InterstitialAdListener {
                override fun onAdLoaded(a: Ad) { AdsHost.tracker.onAdEvent("ad_loaded", "fb_interstitial", placementId); slotAd?.destroy(); slotAd = ad; slotAt = android.os.SystemClock.elapsedRealtime(); slotLoading = false }
                override fun onError(a: Ad, error: AdError) {
                    logFailed("fb_interstitial", placementId, error); slotLoading = false; ad.destroy()
                    if (slotAd === ad) slotAd = null
                    else if (slotShown === ad && slotClosed != null) { slotShown = null; AdKit.fullScreenShowing = false; val c = slotClosed; slotClosed = null; c?.invoke() }
                }
                override fun onInterstitialDisplayed(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_displayed", "fb_interstitial", placementId)
                }
                override fun onInterstitialDismissed(a: Ad) {
                    if (slotShown === ad) slotShown = null
                    AdKit.fullScreenShowing = false
                    AdsHost.tracker.onAdEvent("ad_closed", "fb_interstitial", placementId)
                    ad.destroy()
                    val c = slotClosed
                    slotClosed = null
                    c?.invoke()
                }
                override fun onAdClicked(a: Ad) { AdCounters.markAdClick() }
                override fun onLoggingImpression(a: Ad) {}
            }).build())
        }
    }

    private var slotShown: InterstitialAd? = null

    /** Shows the preloaded ad if one is ready; [onClosed] runs when it closes. false = none ready. */
    fun showPreloadedInterstitial(activity: Activity, format: AdFormat, onClosed: () -> Unit): Boolean {
        val ad = slotAd ?: return false
        if (!slotReady() || !alive(activity) || AdKit.fullScreenShowing) return false
        slotAd = null
        slotShown = ad
        slotClosed = onClosed
        AdKit.fullScreenShowing = true
        if (!ad.show()) { AdKit.fullScreenShowing = false; slotClosed = null; slotShown = null; ad.destroy(); return false }
        AdGate.recordShown(activity, format)
        return true
    }

    // ---------------- rewarded video ----------------

    fun showRewarded(activity: Activity, placementId: String, waitMs: Long, onRewarded: () -> Unit, onClosed: () -> Unit, onFailed: () -> Unit) {
        var finished = false
        var displayed = false
        val timeout = Runnable { if (!displayed && !finished) { finished = true; onFailed() } }
        main.postDelayed(timeout, waitMs)
        whenReady(activity) {
            if (finished) return@whenReady
            AdsHost.tracker.onAdEvent("ad_request", "fb_rewarded", placementId)
            val ad = com.facebook.ads.RewardedVideoAd(activity.applicationContext, placementId)
            ad.loadAd(ad.buildLoadAdConfig().withAdListener(object : com.facebook.ads.RewardedVideoAdListener {
                override fun onAdLoaded(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_loaded", "fb_rewarded", placementId)
                    if (finished || !alive(activity) || AdKit.fullScreenShowing || !ad.isAdLoaded) { ad.destroy(); if (!finished) { finished = true; main.removeCallbacks(timeout); onFailed() }; return }
                    main.removeCallbacks(timeout)
                    displayed = true
                    AdKit.fullScreenShowing = true
                    AdGate.recordShown(activity, AdFormat.REWARDED)
                    if (!ad.show()) { AdKit.fullScreenShowing = false; ad.destroy(); finished = true; onFailed() }
                    else AdsHost.tracker.onAdEvent("ad_displayed", "fb_rewarded", placementId)
                }
                override fun onError(a: Ad, error: AdError) {
                    logFailed("fb_rewarded", placementId, error)
                    ad.destroy()
                    if (!finished) { finished = true; main.removeCallbacks(timeout); if (displayed) { AdKit.fullScreenShowing = false; onClosed() } else onFailed() }
                }
                override fun onRewardedVideoCompleted() {
                    AdsHost.tracker.onAdEvent("ad_reward_earned", "fb_rewarded", placementId)
                    onRewarded()
                }
                override fun onRewardedVideoClosed() {
                    AdKit.fullScreenShowing = false
                    AdsHost.tracker.onAdEvent("ad_closed", "fb_rewarded", placementId)
                    ad.destroy()
                    if (!finished) { finished = true; onClosed() }
                }
                override fun onAdClicked(a: Ad) { AdCounters.markAdClick() }
                override fun onLoggingImpression(a: Ad) {}
            }).build())
        }
    }

    // ---------------- banner ----------------

    private fun bannerSize(type: String): AdSize = when (type) {
        "banner_100" -> AdSize.BANNER_HEIGHT_90
        "banner_250" -> AdSize.RECTANGLE_HEIGHT_250
        else -> AdSize.BANNER_HEIGHT_50
    }

    fun showBanner(activity: Activity, frame: FrameLayout, placementId: String, type: String, onResult: (Boolean) -> Unit) {
        whenReady(activity) {
            if (!alive(activity)) { onResult(false); return@whenReady }
            AdsHost.tracker.onAdEvent("ad_request", "fb_banner", placementId)
            val view = AdView(activity, placementId, bannerSize(type))
            val stop = destroyWith(activity) { view.destroy() }
            var answered = false
            fun answer(ok: Boolean) { if (!answered) { answered = true; onResult(ok) } }
            val timeout = Runnable { if (!answered) { stop(); view.destroy(); answer(false) } }
            main.postDelayed(timeout, LOAD_TIMEOUT_MS)
            view.loadAd(view.buildLoadAdConfig().withAdListener(object : AdListener {
                override fun onAdLoaded(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_loaded", "fb_banner", placementId)
                    main.removeCallbacks(timeout)
                    if (answered) return
                    if (!alive(activity)) { stop(); view.destroy(); answer(false); return }
                    for (i in 0 until frame.childCount) {
                        val child = frame.getChildAt(i)
                        (child as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
                        (child as? AdView)?.destroy()
                        (child as? com.google.android.gms.ads.AdView)?.destroy()
                    }
                    view.setTag(R.id.fr_banner, "banner_loaded")
                    frame.removeAllViews()
                    frame.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                    frame.visibility = View.VISIBLE
                    AdsHost.tracker.onAdEvent("ad_displayed", "fb_banner", placementId)
                    answer(true)
                }
                override fun onError(a: Ad, error: AdError) {
                    logFailed("fb_banner", placementId, error)
                    main.removeCallbacks(timeout)
                    if (answered) return
                    stop(); view.destroy(); answer(false)
                }
                override fun onAdClicked(a: Ad) { AdCounters.markAdClick() }
                override fun onLoggingImpression(a: Ad) {}
            }).build())
        }
    }

    // ---------------- native ----------------

    private fun nativeLayout(type: String): Int = when (type) {
        "native_50" -> R.layout.ads_fb_native_50
        "native_100" -> R.layout.ads_fb_native_100
        "native_300" -> R.layout.ads_fb_native_300
        "native_full" -> R.layout.ads_fb_native_full
        else -> R.layout.ads_fb_native_200
    }

    fun showNative(activity: Activity, frame: FrameLayout, placementId: String, type: String, onResult: (Boolean) -> Unit) {
        loadNative(activity, placementId, type) { layout, _ ->
            if (layout == null) { onResult(false); return@loadNative }
            for (i in 0 until frame.childCount) (frame.getChildAt(i) as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
            (frame.getTag(R.id.ad_media) as? com.google.android.gms.ads.nativead.NativeAd)?.destroy()
            frame.setTag(R.id.ad_media, null)
            layout.setTag(R.id.fr_banner, "ad_loaded")
            frame.removeAllViews()
            val height = if (type == "native_full") ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
            frame.addView(layout, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
            frame.visibility = View.VISIBLE
            AdsHost.tracker.onAdEvent("ad_displayed", "fb_native", placementId)
            onResult(true)
        }
    }

    internal fun loadNative(activity: Activity, placementId: String, type: String, bindToActivity: Boolean = true, onReady: (NativeAdLayout?, release: (() -> Unit)?) -> Unit) {
        whenReady(activity) {
            if (!alive(activity)) { onReady(null, null); return@whenReady }
            AdsHost.tracker.onAdEvent("ad_request", "fb_native", placementId)
            val nativeAd = NativeAd(activity, placementId)
            val stop = if (bindToActivity) destroyWith(activity) { nativeAd.destroy() } else ({})
            var answered = false
            fun answer(l: NativeAdLayout?, r: (() -> Unit)?) { if (!answered) { answered = true; onReady(l, r) } }
            val timeout = Runnable { if (!answered) { stop(); nativeAd.destroy(); answer(null, null) } }
            main.postDelayed(timeout, LOAD_TIMEOUT_MS)
            nativeAd.loadAd(nativeAd.buildLoadAdConfig().withAdListener(object : NativeAdListener {
                override fun onAdLoaded(a: Ad) {
                    AdsHost.tracker.onAdEvent("ad_loaded", "fb_native", placementId)
                    main.removeCallbacks(timeout)
                    if (answered) return
                    if (!alive(activity) || nativeAd.isAdInvalidated) { stop(); nativeAd.destroy(); answer(null, null); return }
                    val layout = try { bindNative(activity, nativeAd, type) } catch (e: Exception) {
                        AdsHost.tracker.onNonFatal("Meta native bind failed", e); stop(); nativeAd.destroy(); answer(null, null); return
                    }
                    answer(layout) { stop(); nativeAd.destroy() }
                }
                override fun onError(a: Ad, error: AdError) {
                    logFailed("fb_native", placementId, error)
                    main.removeCallbacks(timeout); stop(); nativeAd.destroy(); answer(null, null)
                }
                override fun onAdClicked(a: Ad) { AdCounters.markAdClick() }
                override fun onLoggingImpression(a: Ad) {}
                override fun onMediaDownloaded(a: Ad) {}
            }).build())
        }
    }

    private fun bindNative(activity: Activity, ad: NativeAd, type: String): NativeAdLayout {
        val layout = LayoutInflater.from(activity).inflate(nativeLayout(type), null) as NativeAdLayout
        applyNativeColors(layout)
        val headline = layout.findViewById<TextView>(R.id.ad_headline)?.also { it.text = ad.adHeadline ?: ad.advertiserName }
        val advertiser = layout.findViewById<TextView>(R.id.ad_advertiser)?.also {
            if (ad.advertiserName.isNullOrEmpty()) it.visibility = View.GONE else { it.text = ad.advertiserName; it.visibility = View.VISIBLE }
        }
        val body = layout.findViewById<TextView>(R.id.ad_body)?.also {
            if (ad.adBodyText.isNullOrEmpty()) it.visibility = View.INVISIBLE else { it.visibility = View.VISIBLE; it.text = ad.adBodyText }
        }
        val cta = layout.findViewById<TextView>(R.id.ad_call_to_action)?.also {
            if (!ad.hasCallToAction() || ad.adCallToAction.isNullOrEmpty()) it.visibility = View.INVISIBLE else { it.visibility = View.VISIBLE; it.text = ad.adCallToAction }
        }
        val icon = layout.findViewById<MediaView>(R.id.ad_app_icon)
        val media = layout.findViewById<MediaView>(R.id.ad_media)
        val clickable = listOfNotNull<View>(headline, advertiser, body, cta)
        if (media != null && icon != null) ad.registerViewForInteraction(layout, media, icon, clickable)
        else if (media != null) ad.registerViewForInteraction(layout, media, clickable)
        else if (icon != null) ad.registerViewForInteraction(layout, icon, clickable)
        layout.addView(AdOptionsView(activity, ad, layout), FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        return layout
    }

    // ---------------- full-screen native ----------------

    fun showNativeFull(activity: Activity, placementId: String, waitMs: Long, closeDelayMs: Long, onResult: (Boolean) -> Unit) {
        var finished = false
        var displayed = false
        fun end(shown: Boolean) { if (!finished) { finished = true; onResult(shown) } }
        val timeout = Runnable { if (!displayed) end(false) }
        main.postDelayed(timeout, waitMs)
        loadNative(activity, placementId, "native_full") { layout, release ->
            if (layout == null || finished || !alive(activity) || AdKit.fullScreenShowing) {
                main.removeCallbacks(timeout)
                release?.invoke()
                end(false)
                return@loadNative
            }
            main.removeCallbacks(timeout)
            displayed = true
            val dialog = android.app.Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            val root = FrameLayout(activity)
            root.addView(layout, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            val close = TextView(activity).apply {
                text = "✕"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setBackgroundColor(0x99000000.toInt()); visibility = View.INVISIBLE
                setOnClickListener { dialog.dismiss() }
            }
            val size = dp(activity, 40)
            root.addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START).apply { setMargins(size / 4, size / 2, 0, 0) })
            dialog.setContentView(root)
            dialog.setCancelable(false)
            var stopObserver: () -> Unit = {}
            dialog.setOnDismissListener {
                stopObserver()
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_closed", "fb_native_full", placementId)
                release?.invoke()
                end(true)
            }
            stopObserver = destroyWith(activity) { if (dialog.isShowing) dialog.dismiss() else { AdKit.fullScreenShowing = false; end(true) } }
            AdKit.fullScreenShowing = true
            AdGate.recordShown(activity, AdFormat.NATIVE_FULL)
            dialog.show()
            AdsHost.tracker.onAdEvent("ad_displayed", "fb_native_full", placementId)
            main.postDelayed({ if (dialog.isShowing) { close.visibility = View.VISIBLE; dialog.setCancelable(true) } }, closeDelayMs)
        }
    }

    private fun dp(c: Context, v: Int) = (v * c.resources.displayMetrics.density).toInt()

    private fun destroyWith(activity: Activity, release: () -> Unit): () -> Unit {
        val lifecycle = (activity as? LifecycleOwner)?.lifecycle ?: return {}
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { lifecycle.removeObserver(this); runCatching(release) }
        }
        lifecycle.addObserver(observer)
        return { lifecycle.removeObserver(observer) }
    }

    private const val LOAD_TIMEOUT_MS = 8000L
}
