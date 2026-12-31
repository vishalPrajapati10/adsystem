package com.vishal.adsystem

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.MutableLiveData
import com.facebook.shimmer.ShimmerFrameLayout
import com.google.android.gms.ads.nativead.NativeAd

@SuppressLint("StaticFieldLeak")
object AdsManager {

    val nativeLanguageAdLive = MutableLiveData<LoadedNative?>()
    val nativeLanguageClickAdLive = MutableLiveData<LoadedNative?>()
    val nativeOnboarding1AdLive = MutableLiveData<LoadedNative?>()
    val nativeOnboarding2AdLive = MutableLiveData<LoadedNative?>()
    val nativeOnboarding3AdLive = MutableLiveData<LoadedNative?>()
    val nativeAdOnBoardingFullLive = MutableLiveData<LoadedNative?>()

    private val loadingSlots = mutableSetOf<MutableLiveData<LoadedNative?>>()

    private fun loadNativeInternal(
        activity: Activity,
        config: AdUnitConfig,
        layoutRes: Int,
        liveData: MutableLiveData<LoadedNative?>,
        shouldDisplay: Boolean = true,
        fallbackId: String? = null,
    ) {
        if (!config.isEnable
            || AdsPolicy.isAdFree(activity)
            || !activity.isNetworkConnected()
            || !shouldDisplay
            || !AdGate.switchOn(AdFormat.NATIVE)
        ) {
            liveData.postValue(null)
            return
        }
        if (!loadingSlots.add(liveData)) return
        fun loadAdmob(done: (LoadedNative?) -> Unit) {
            if (config.id.isBlank()) { done(null); return }
            NativeAds.load(activity, config.id, layoutRes,
                onLoaded = { done(it) },
                onFailed = {
                    if (!fallbackId.isNullOrBlank() && fallbackId != config.id) {
                        NativeAds.load(activity, fallbackId, layoutRes, { done(it) }, { done(null) })
                    } else done(null)
                })
        }
        val finish: (LoadedNative?) -> Unit = { loaded ->
            loadingSlots.remove(liveData)
            liveData.postValue(loaded)
        }
        val policy = AdGate.policy()
        if (!policy.admobFirst(AdFormat.NATIVE) || config.id.isBlank()) {
            AdFallback.nativeView(
                activity, typeOfLayout(layoutRes), layoutRes,
                steps = policy.chain(AdFormat.NATIVE),
                onAdMob = ::loadAdmob,
                onReady = finish,
            )
            return
        }
        loadAdmob { loaded ->
            if (loaded != null) finish(loaded)
            else AdFallback.nativeView(activity, typeOfLayout(layoutRes), layoutRes, onReady = finish)
        }
    }

    @JvmOverloads
    fun nativeAdLayout(type: String, fallback: String = "native_200", customLayoutRes: Int = 0): Int = when (if (type in NATIVE_TYPES) type else fallback) {
        "native_50" -> R.layout.ads_layout_native_50
        "native_100" -> R.layout.ads_layout_native_100
        "native_300" -> R.layout.ads_layout_native_300
        "native_full" -> R.layout.ads_layout_native_full
        "native_cust" -> customLayoutRes.takeIf { it != 0 } ?: AdsHost.customNativeLayoutRes.takeIf { it != 0 } ?: R.layout.ads_layout_native_200
        else -> R.layout.ads_layout_native_200
    }

    private fun typeOfLayout(layoutRes: Int): String = when (layoutRes) {
        R.layout.ads_layout_native_50 -> "native_50"
        R.layout.ads_layout_native_100 -> "native_100"
        R.layout.ads_layout_native_300 -> "native_300"
        R.layout.ads_layout_native_full -> "native_full"
        else -> "native_200"
    }

    @JvmOverloads
    fun nativeShimmerLayout(type: String, fallback: String = "native_200", customShimmerRes: Int = 0): Int = when (if (type in NATIVE_TYPES) type else fallback) {
        "native_50" -> R.layout.ads_layout_shimmer_native_50
        "native_100" -> R.layout.ads_layout_shimmer_native_100
        "native_300" -> R.layout.ads_layout_shimmer_native_300
        "native_full" -> R.layout.ads_layout_shimmer_native_full
        "native_cust" -> customShimmerRes.takeIf { it != 0 } ?: AdsHost.customNativeShimmerLayoutRes.takeIf { it != 0 } ?: R.layout.ads_layout_shimmer_native_200
        else -> R.layout.ads_layout_shimmer_native_200
    }

    private val NATIVE_TYPES = setOf("native_50", "native_100", "native_200", "native_300", "native_full", "native_cust")

    val BANNER_TYPES = setOf("banner", "banner_100", "banner_250", "banner_adp", "banner_coll")

    fun languageNativeType(): String = AdRemoteConfig.getInstance().unit("language_type").type.takeIf { it in NATIVE_TYPES || it in BANNER_TYPES } ?: "native_300"

    fun onboardingNativeType(page: Int): String = AdRemoteConfig.getInstance().unit("onboarding_type_$page").type.takeIf { it in NATIVE_TYPES } ?: "native_300"

    private const val NATIVE_SHIMMER_TAG = "native_shimmer"
    private const val LOADED_TAG = "ad_loaded"

    private fun hasLoadedNative(frame: FrameLayout): Boolean =
        frame.getTag(R.id.ad_media) is NativeAd ||
            (0 until frame.childCount).any { frame.getChildAt(it).getTag(R.id.fr_banner) == LOADED_TAG }

    private fun ensureNativeShimmer(activity: Activity, frame: FrameLayout, type: String): ShimmerFrameLayout? {
        if (hasLoadedNative(frame)) return null
        frame.findViewWithTag<ShimmerFrameLayout>(NATIVE_SHIMMER_TAG)?.let {
            frame.visibility = android.view.View.VISIBLE
            it.startShimmer()
            return it
        }
        val shimmerView = LayoutInflater.from(activity).inflate(nativeShimmerLayout(type), frame, false) as ShimmerFrameLayout
        shimmerView.tag = NATIVE_SHIMMER_TAG
        frame.removeAllViews()
        frame.addView(shimmerView)
        frame.visibility = android.view.View.VISIBLE
        shimmerView.startShimmer()
        return shimmerView
    }

    private fun hideNativeIfNotLoaded(frame: FrameLayout) {
        if (hasLoadedNative(frame)) return
        for (i in 0 until frame.childCount) (frame.getChildAt(i) as? ShimmerFrameLayout)?.stopShimmer()
        frame.removeAllViews()
        frame.visibility = android.view.View.GONE
    }

    @JvmOverloads
    fun loadNativeBottom(activity: Activity, frame: FrameLayout, config: AdUnitConfig, type: String = "native", customLayoutRes: Int = 0) {
        if (!config.isEnable || AdsPolicy.isAdFree(activity) || !activity.isNetworkConnected()) return
        if (!AdGate.switchOn(AdFormat.NATIVE)) { hideNativeIfNotLoaded(frame); return }
        val policy = AdGate.policy()
        val steps = policy.chain(AdFormat.NATIVE)
        if (steps.isEmpty()) { hideNativeIfNotLoaded(frame); return }
        ensureNativeShimmer(activity, frame, type)
        if (!policy.admobFirst(AdFormat.NATIVE) || config.id.isBlank()) {
            AdFallback.frame(
                activity, frame, AdFormat.NATIVE, type,
                steps = steps,
                onAdMob = { onFail ->
                    if (config.id.isBlank()) onFail()
                    else loadAdmobNativeBottom(activity, frame, config, type, customLayoutRes = customLayoutRes, onFallbackFailed = onFail)
                },
            ) { hideNativeIfNotLoaded(frame) }
            return
        }
        loadAdmobNativeBottom(activity, frame, config, type, customLayoutRes = customLayoutRes)
    }

    private fun loadAdmobNativeBottom(activity: Activity, frame: FrameLayout, config: AdUnitConfig, type: String, customLayoutRes: Int = 0, onFallbackFailed: (() -> Unit)? = null) {
        val adRes = nativeAdLayout(type, customLayoutRes = customLayoutRes)
        val hasAd = hasLoadedNative(frame)
        val shimmer = ensureNativeShimmer(activity, frame, type)
        NativeAds.load(activity, config.id, adRes,
            onLoaded = { nativeAd ->
                frame.post {
                    if (activity.isDestroyed || activity.isFinishing) { nativeAd.destroy(); return@post }
                    (frame.getTag(R.id.ad_media) as? NativeAd)?.destroy()
                    frame.setTag(R.id.ad_media, nativeAd.ad)
                    frame.visibility = android.view.View.VISIBLE
                    populateNativeAdView(activity, nativeAd, frame, shimmer ?: ShimmerFrameLayout(activity))
                }
            },
            onFailed = {
                frame.post {
                    if (!hasAd && !activity.isFinishing && !activity.isDestroyed) {
                        if (onFallbackFailed != null) {
                            onFallbackFailed()
                        } else {
                            AdFallback.frame(activity, frame, AdFormat.NATIVE, type) { hideNativeIfNotLoaded(frame) }
                        }
                    }
                }
            })
    }

    fun loadNativeLanguage(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_language_1 else AdRemoteConfig.native_language_2
        val fallback = (if (isFirst) AdRemoteConfig.native_language_1_click else AdRemoteConfig.native_language_2_click).id
        loadNativeInternal(
            activity,
            config,
            layoutRes,
            nativeLanguageAdLive,
            fallbackId = fallback
        )
    }

    fun loadNativeLanguageClick(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_language_1_click else AdRemoteConfig.native_language_2_click
        loadNativeInternal(
            activity,
            config,
            layoutRes,
            nativeLanguageClickAdLive
        )
    }

    fun loadNativeOnboarding1(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_onboarding_1_1 else AdRemoteConfig.native_onboarding_2_1
        loadNativeInternal(
            activity,
            config,
            layoutRes,
            nativeOnboarding1AdLive
        )
    }

    fun loadNativeOnboarding2(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_onboarding_1_2 else AdRemoteConfig.native_onboarding_2_2
        loadNativeInternal(activity, config, layoutRes, nativeOnboarding2AdLive)
    }

    fun loadNativeOnboarding3(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_onboarding_1_3 else AdRemoteConfig.native_onboarding_2_3
        loadNativeInternal(activity, config, layoutRes, nativeOnboarding3AdLive)
    }

    fun loadNativeOnboardingFull(activity: Activity, isFirst: Boolean, layoutRes: Int) {
        val config =
            if (isFirst) AdRemoteConfig.native_onboarding_fullscreen_1_3 else AdRemoteConfig.native_onboarding_fullscreen_2_3
        loadNativeInternal(
            activity,
            config,
            layoutRes,
            nativeAdOnBoardingFullLive,
            AdsPolicy.uaAllowed(config.enableUaCheck)
        )
    }

    private val onboardingSlot = InterstitialAds.Slot {
        if (AdGate.policy().admobOn(AdFormat.INTERSTITIAL)) AdRemoteConfig.inter_onboarding.takeIf { it.isEnable }?.id.orEmpty() else ""
    }

    fun loadInterOnboarding(context: Context) { onboardingSlot.preload(context); FallbackSlots.preload(context) }

    fun showInterOnboarding(activity: Activity, onAction: () -> Unit) {
        if (!AdGate.allow(activity, AdFormat.INTERSTITIAL, "onboarding")) { onAction(); return }
        val shown = FallbackSlots.show(
            activity, AdFormat.INTERSTITIAL,
            admobShow = { onboardingSlot.take()?.let { ad -> InterstitialAds.show(activity, ad, onAction); true } ?: false },
            onClosed = onAction,
        )
        if (!shown) onAction()
    }

    private val clickSlot = InterstitialAds.Slot {
        if (AdGate.policy().admobOn(AdFormat.INTERSTITIAL)) AdRemoteConfig.inter_count.takeIf { it.isEnable }?.id.orEmpty() else ""
    }
    private var counting = false
    private var clickCount = 0
    private var lastInterShownAt = 0L

    fun startInterCounting(context: Context) {
        if (counting) return
        counting = true
        loadInterCount(context)
    }

    private fun loadInterCount(context: Context) { clickSlot.preload(context); FallbackSlots.preload(context) }

    private fun gapPassed(): Boolean {
        if (lastInterShownAt == 0L) return true
        val gapMs = AdRemoteConfig.getInstance().interMinGapSeconds * 1000L
        return android.os.SystemClock.elapsedRealtime() - lastInterShownAt >= gapMs
    }

    fun onClick(activity: Activity, proceed: () -> Unit) {
        if (AdKit.fullScreenShowing) return
        if (!counting || activity.isFinishing || !AdsPolicy.canShow(activity)) { proceed(); return }
        val rules = AdRemoteConfig.getInstance()
        if (rules.interEveryClicks == 0 && rules.interMinGapSeconds == 0) { proceed(); return }
        clickCount++
        val clicksOk = rules.interEveryClicks == 0 || clickCount >= rules.interEveryClicks
        val gapOk = rules.interMinGapSeconds == 0 || gapPassed()
        if (!clicksOk || !gapOk) { proceed(); return }
        showReadyInter(activity, proceed)
    }

    fun showInterNow(activity: Activity, proceed: () -> Unit) {
        if (AdKit.fullScreenShowing) return
        if (!counting || activity.isFinishing || !AdsPolicy.canShow(activity)) { proceed(); return }
        showReadyInter(activity, proceed)
    }

    fun showPreloadedInter(activity: Activity, onClosed: () -> Unit): Boolean {
        val ad = clickSlot.take() ?: return false
        clickCount = 0
        lastInterShownAt = android.os.SystemClock.elapsedRealtime()
        InterstitialAds.show(activity, ad) {
            loadInterCount(activity.applicationContext)
            onClosed()
        }
        return true
    }

    private fun showReadyInter(activity: Activity, proceed: () -> Unit) {
        if (!AdGate.allow(activity, AdFormat.INTERSTITIAL, "click")) { proceed(); return }
        val app = activity.applicationContext
        val shown = FallbackSlots.show(
            activity, AdFormat.INTERSTITIAL,
            admobShow = { clickSlot.take()?.let { ad -> InterstitialAds.show(activity, ad) { loadInterCount(app); proceed() }; true } ?: false },
            onClosed = { loadInterCount(app); proceed() },
        )
        if (shown) {
            clickCount = 0
            lastInterShownAt = android.os.SystemClock.elapsedRealtime()
        } else {
            loadInterCount(activity)
            proceed()
        }
    }

    fun loadBanner(activity: AppCompatActivity, adUnitConfig: AdUnitConfig, frAds: FrameLayout, isCollapse: Boolean) =
        BannerAds.load(activity, adUnitConfig, frAds, isCollapse)
}
