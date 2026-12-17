package com.vishal.adsystem

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.facebook.shimmer.ShimmerFrameLayout

/**
 * Full-screen ads you can call from any screen (a game over screen, a result screen, a button...), one by one or in a row:
 *
 *     showInterAd(this) { openNext() }
 *     showAppOpenAd(this) { openNext() }
 *     showNativeFullAd(this) { openNext() }
 *     showAdSequence(this, FullAd.INTER, FullAd.NATIVE_FULL, FullAd.APP_OPEN) { openNext() }
 */
enum class FullAd { INTER, APP_OPEN, NATIVE_FULL }

object FullAds {
    const val DEFAULT_WAIT_MS = 6_000L
    const val DEFAULT_CLOSE_DELAY_MS = 1_500L
    private val main = Handler(Looper.getMainLooper())

    private fun formatOf(kind: FullAd) = when (kind) { FullAd.INTER -> AdFormat.INTERSTITIAL; FullAd.APP_OPEN -> AdFormat.APP_OPEN; FullAd.NATIVE_FULL -> AdFormat.NATIVE_FULL }

    internal fun resolveId(kind: FullAd, unitId: String): String? {
        if (unitId.isNotBlank()) return unitId
        val unit = when (kind) {
            FullAd.INTER -> AdRemoteConfig.inter_count
            FullAd.APP_OPEN -> AdRemoteConfig.open_resume
            FullAd.NATIVE_FULL -> AdRemoteConfig.native_onboarding_fullscreen_1_3
        }
        return unit.takeIf { it.isEnable && it.id.isNotBlank() }?.id
    }

    fun show(activity: Activity, kind: FullAd, unitId: String = "", waitMs: Long = DEFAULT_WAIT_MS, closeDelayMs: Long = DEFAULT_CLOSE_DELAY_MS, onDone: () -> Unit = {}) {
        var called = false
        val once = { if (!called) { called = true; onDone() } }
        val format = formatOf(kind)
        if (activity.isFinishing || activity.isDestroyed || !AdGate.allow(activity, format, "full_ads")) { once(); return }
        val id = resolveId(kind, unitId)
        val policy = AdGate.policy()
        fun runAdmob(onNotShown: () -> Unit) {
            if (id == null) { onNotShown(); return }
            val seq = AdCounters.fullScreenSeq()
            val after = { if (AdCounters.fullScreenSeq() != seq) once() else onNotShown() }
            when (kind) {
                FullAd.INTER -> if (unitId.isNotBlank() || !AdsManager.showPreloadedInter(activity, after)) AdKit.showSplashAd(activity, false, id, 0, waitMs, after)
                FullAd.APP_OPEN -> AdKit.showSplashAd(activity, true, id, 0, waitMs, after)
                FullAd.NATIVE_FULL -> showNativeFull(activity, id, waitMs, closeDelayMs, after)
            }
        }
        if (id == null || !policy.admobFirst(format)) {
            AdFallback.fullScreen(
                activity, format,
                steps = policy.chain(format),
                onAdMob = if (id == null) null else ::runAdmob,
                onDone = once,
            )
            return
        }
        runAdmob { AdFallback.fullScreen(activity, format, onDone = once) }
    }

    fun showSplash(activity: Activity, appOpen: Boolean, unitId: String, minMs: Long, timeoutMs: Long, onDone: () -> Unit) {
        if (unitId.isBlank()) { onDone(); return }
        AdKit.showSplashAd(activity, appOpen, unitId, minMs, timeoutMs, onDone)
    }

    fun sequence(activity: Activity, steps: List<FullAd>, unitIds: Map<FullAd, String> = emptyMap(), waitMs: Long = DEFAULT_WAIT_MS, onDone: () -> Unit = {}) {
        fun next(i: Int) {
            if (i >= steps.size || activity.isFinishing || activity.isDestroyed) { onDone(); return }
            show(activity, steps[i], unitIds[steps[i]].orEmpty(), waitMs) { next(i + 1) }
        }
        next(0)
    }

    private fun showNativeFull(activity: Activity, unitId: String, waitMs: Long, closeDelayMs: Long, onDone: () -> Unit) {
        var finished = false
        var shown = false
        val timeout = Runnable { if (!shown) { finished = true; onDone() } }
        main.postDelayed(timeout, waitMs)
        NativeAds.load(activity, unitId, R.layout.ads_layout_native_full, { loaded ->
            main.removeCallbacks(timeout)
            if (finished || activity.isFinishing || activity.isDestroyed) { loaded.destroy(); if (!finished) { finished = true; onDone() }; return@load }
            shown = true
            val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            val root = FrameLayout(activity)
            val adFrame = FrameLayout(activity)
            root.addView(adFrame, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            val close = TextView(activity).apply {
                text = "✕"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setBackgroundColor(0x99000000.toInt()); visibility = View.INVISIBLE
                setOnClickListener { dialog.dismiss() }
            }
            val size = (40 * activity.resources.displayMetrics.density).toInt()
            root.addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply { setMargins(0, size / 2, size / 4, 0) })
            dialog.setContentView(root)
            dialog.setCancelable(false)
            val lifecycle = (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle
            val observer = object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { runCatching { if (dialog.isShowing) dialog.dismiss() } }
            }
            lifecycle?.addObserver(observer)
            dialog.setOnDismissListener {
                lifecycle?.removeObserver(observer)
                AdKit.fullScreenShowing = false
                AdsHost.tracker.onAdEvent("ad_closed", "native_full", unitId)
                loaded.destroy()
                if (!finished) { finished = true; onDone() }
            }
            populateNativeAdView(activity, loaded, adFrame, ShimmerFrameLayout(activity))
            AdKit.fullScreenShowing = true
            AdGate.recordShown(activity, AdFormat.NATIVE_FULL)
            dialog.show()
            AdsHost.tracker.onAdEvent("ad_displayed", "native_full", unitId)
            main.postDelayed({ if (dialog.isShowing) { close.visibility = View.VISIBLE; dialog.setCancelable(true) } }, closeDelayMs)
        }, {
            main.removeCallbacks(timeout)
            if (!finished) { finished = true; onDone() }
        })
    }
}

/** Interstitial ad, then [onDone]. See [FullAds]. */
@JvmOverloads
fun showInterAd(activity: Activity, unitId: String = "", waitMs: Long = FullAds.DEFAULT_WAIT_MS, onDone: () -> Unit = {}) =
    FullAds.show(activity, FullAd.INTER, unitId, waitMs, onDone = onDone)

/** App Open ad, then [onDone]. See [FullAds]. */
@JvmOverloads
fun showAppOpenAd(activity: Activity, unitId: String = "", waitMs: Long = FullAds.DEFAULT_WAIT_MS, onDone: () -> Unit = {}) =
    FullAds.show(activity, FullAd.APP_OPEN, unitId, waitMs, onDone = onDone)

/** Full-screen native ad with a close X (shown after [closeDelayMs]), then [onDone]. See [FullAds]. */
@JvmOverloads
fun showNativeFullAd(activity: Activity, unitId: String = "", waitMs: Long = FullAds.DEFAULT_WAIT_MS, closeDelayMs: Long = FullAds.DEFAULT_CLOSE_DELAY_MS, onDone: () -> Unit = {}) =
    FullAds.show(activity, FullAd.NATIVE_FULL, unitId, waitMs, closeDelayMs, onDone)

/** The given full-screen ads one after the other, then [onDone]. See [FullAds]. */
@JvmOverloads
fun showAdSequence(activity: Activity, vararg steps: FullAd, waitMs: Long = FullAds.DEFAULT_WAIT_MS, onDone: () -> Unit = {}) =
    FullAds.sequence(activity, steps.toList(), waitMs = waitMs, onDone = onDone)

/** Rewarded ad, calling [onRewarded] if earned, then [onClosed] (or [onFailed] if none loaded). */
@JvmOverloads
fun showRewardAd(
    activity: Activity,
    unitId: String = AdRemoteConfig.getInstance().reward.id,
    onRewarded: () -> Unit,
    onClosed: () -> Unit = {},
    onFailed: () -> Unit = {},
    timeoutMs: Long = 8000L,
) = RewardAds.loadAndShow(activity, unitId, onRewarded, onClosed, onFailed, timeoutMs)
