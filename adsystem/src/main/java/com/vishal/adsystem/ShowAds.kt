package com.vishal.adsystem

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.LayoutRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.WeakHashMap

/**
 * ONE function for every banner and native ad of the app (any screen, any game screen).
 * Only [activity] and [frame] are needed; every other parameter is optional:
 *
 *     showAd(this, frAds)                                  // adaptive banner, shown, no refresh
 *     showAd(this, frAds, "banner_250")                    // 300x250 banner, shown, no refresh
 *     showAd(this, frAds, "native_200", refreshSeconds = 20) // refreshes every 20 s
 *     showAd(this, frAds, "native_cust", customLayoutRes = R.layout.my_native) // app custom native
 *     showAd(this, frAds, false)                           // remove the ad
 */
@JvmOverloads
fun showAd(
    activity: AppCompatActivity,
    frame: FrameLayout,
    adType: String = ShowAds.DEFAULT_TYPE,
    isShow: Boolean = true,
    isRefresh: Boolean? = null,
    refreshSeconds: Int = 0,
    @LayoutRes customLayoutRes: Int = 0,
) {
    val refresh = isRefresh ?: (refreshSeconds > 0)
    val seconds = if (refreshSeconds > 0) refreshSeconds else ShowAds.DEFAULT_REFRESH_SECONDS
    ShowAds.show(activity, frame, adType, isShow, refresh, seconds, customLayoutRes = customLayoutRes)
}

/**
 * Shows the screen's ad configured in Firebase Remote Config / assets/ad_config.json under [screenKey]
 * (e.g. `"type": "native_cust,true,false,30"`), falling back to [defaultType] when not configured.
 */
@JvmOverloads
fun showScreenAd(
    activity: AppCompatActivity,
    frame: FrameLayout,
    screenKey: String,
    defaultType: String = ShowAds.DEFAULT_TYPE,
    defaultRefreshSeconds: Int = 0,
    @LayoutRes customLayoutRes: Int = 0,
) {
    ShowAds.showScreen(activity, frame, screenKey, defaultType, defaultRefreshSeconds, customLayoutRes)
}

/** Short form: showAd(this, frAds, false) removes the ad of the frame, showAd(this, frAds, true) shows the default adaptive banner. */
fun showAd(activity: AppCompatActivity, frame: FrameLayout, isShow: Boolean) =
    showAd(activity, frame, ShowAds.DEFAULT_TYPE, isShow)

object ShowAds {

    const val MIN_REFRESH_SECONDS = 10
    const val DEFAULT_REFRESH_SECONDS = 30
    const val DEFAULT_TYPE = "banner_adp"

    private val BANNER_TYPES = AdsManager.BANNER_TYPES
    private val NATIVE_TYPES = setOf("native_50", "native_100", "native_200", "native_300", "native_cust")

    private val running = WeakHashMap<FrameLayout, Runner>()

    fun showScreen(
        activity: AppCompatActivity,
        frame: FrameLayout,
        screenKey: String,
        defaultType: String = DEFAULT_TYPE,
        defaultRefreshSeconds: Int = 0,
        @LayoutRes customLayoutRes: Int = 0,
    ) {
        if (!AdRemoteConfig.isInitialized()) {
            val refresh = defaultRefreshSeconds > 0
            show(activity, frame, defaultType, true, refresh, if (refresh) defaultRefreshSeconds else DEFAULT_REFRESH_SECONDS, customLayoutRes = customLayoutRes)
            return
        }
        val cfg = AdRemoteConfig.getInstance()
        val unit = cfg.ads[screenKey]
        if (unit == null) {
            val refresh = defaultRefreshSeconds > 0
            show(activity, frame, defaultType, cfg.adsShow, refresh, if (refresh) defaultRefreshSeconds else DEFAULT_REFRESH_SECONDS, customLayoutRes = customLayoutRes)
            return
        }
        val adType = unit.type.ifEmpty { defaultType }
        val refreshSec = unit.reloadIntervalSeconds ?: defaultRefreshSeconds
        val unitId = if (adType.startsWith("native")) unit.nativeId else unit.id
        show(activity, frame, adType, cfg.adsShow && unit.isEnable, refreshSec > 0, if (refreshSec > 0) refreshSec else DEFAULT_REFRESH_SECONDS, unitId, customLayoutRes)
    }

    @JvmOverloads
    fun show(activity: AppCompatActivity, frameId: Int, unit: AdUnitConfig, @LayoutRes customLayoutRes: Int = 0) {
        val frame = activity.findViewById<FrameLayout?>(frameId) ?: return
        val adType = unit.type.ifEmpty { DEFAULT_TYPE }
        val refreshSec = unit.reloadIntervalSeconds ?: 0
        val unitId = if (adType.startsWith("native")) unit.nativeId else unit.id
        show(activity, frame, adType, unit.isEnable, refreshSec > 0, if (refreshSec > 0) refreshSec else DEFAULT_REFRESH_SECONDS, unitId, customLayoutRes)
    }

    @JvmOverloads
    fun show(
        activity: AppCompatActivity,
        frame: FrameLayout,
        adType: String,
        isShow: Boolean,
        isRefresh: Boolean,
        refreshSeconds: Int,
        unitId: String = "",
        @LayoutRes customLayoutRes: Int = 0,
    ) {
        val previous = running.remove(frame)
        previous?.stop()
        val t = adType.trim().lowercase().ifEmpty { DEFAULT_TYPE }.let { if (it == "native") "native_200" else it }
        if (previous != null && (previous.type != t || previous.customLayoutRes != customLayoutRes)) clear(frame)
        val known = t in BANNER_TYPES || t in NATIVE_TYPES
        val formatOn = AdGate.switchOn(if (t in BANNER_TYPES) AdFormat.BANNER else AdFormat.NATIVE)
        if (!isShow || !known || !formatOn || !AdRemoteConfig.isInitialized() || !AdsPolicy.canShow(activity)) {
            hide(frame)
            return
        }
        val base = AdRemoteConfig.getInstance().unit("bottom_default")
        val isNative = t in NATIVE_TYPES
        val id = unitId.ifBlank { if (isNative) base.nativeId else base.bannerId }
        if (id.isBlank() && AdGate.policy().extras(if (isNative) AdFormat.NATIVE else AdFormat.BANNER).isEmpty()) { hide(frame); return }
        val config = AdUnitConfig(id = id, isEnable = true, type = t)
        val runner = Runner(activity, frame, config, isNative, if (isRefresh) refreshSeconds.coerceAtLeast(MIN_REFRESH_SECONDS) else 0, customLayoutRes)
        running[frame] = runner
        runner.start()
    }

    private fun hide(frame: FrameLayout) {
        clear(frame)
        frame.visibility = View.GONE
    }

    private fun clear(frame: FrameLayout) {
        for (i in frame.childCount - 1 downTo 0) {
            val child = frame.getChildAt(i)
            (child as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
            (child as? com.google.android.gms.ads.AdView)?.destroy()
            (child as? com.facebook.ads.AdView)?.destroy()
        }
        (frame.getTag(R.id.ad_media) as? com.google.android.gms.ads.nativead.NativeAd)?.destroy()
        frame.setTag(R.id.ad_media, null)
        frame.removeAllViews()
    }

    private class Runner(
        private val activity: AppCompatActivity,
        private val frame: FrameLayout,
        private val config: AdUnitConfig,
        private val isNative: Boolean,
        private val everySeconds: Int,
        @LayoutRes val customLayoutRes: Int = 0,
    ) : DefaultLifecycleObserver {

        val type: String get() = config.type
        private val handler = Handler(Looper.getMainLooper())
        private var stopped = false
        private val tick = object : Runnable {
            override fun run() {
                if (stopped || activity.isDestroyed || activity.isFinishing) return
                load()
                if (everySeconds > 0) handler.postDelayed(this, everySeconds * 1000L)
            }
        }

        fun start() {
            activity.lifecycle.addObserver(this)
        }

        fun stop() {
            stopped = true
            handler.removeCallbacksAndMessages(null)
            activity.lifecycle.removeObserver(this)
        }

        private fun load() {
            if (!AdsPolicy.canShow(activity)) { hide(frame); return }
            if (isNative) AdsManager.loadNativeBottom(activity, frame, config, config.type, customLayoutRes)
            else BannerAds.load(activity, config, frame, config.type == "banner_coll")
        }

        override fun onResume(owner: LifecycleOwner) {
            if (stopped) return
            handler.removeCallbacks(tick)
            if (frame.childCount == 0) handler.post(tick)
            else if (everySeconds > 0) handler.postDelayed(tick, everySeconds * 1000L)
        }

        override fun onPause(owner: LifecycleOwner) = handler.removeCallbacksAndMessages(null)

        override fun onDestroy(owner: LifecycleOwner) {
            stopped = true
            handler.removeCallbacksAndMessages(null)
            if (running[frame] === this) running.remove(frame)
        }
    }
}
