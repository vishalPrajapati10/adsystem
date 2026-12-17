package com.vishal.adsystem

import android.app.Activity
import android.widget.FrameLayout

/**
 * The fallback / ordered chain runner (config ad_priority / ad_fallback / ad_fall): tries each network in [steps] in order
 * ("admob", "facebook", "quiz"). [onNone] / [onDone] runs when an ad finished showing or no step showed anything.
 */
object AdFallback {
    private const val FULL_WAIT_MS = 5_000L

    /** Banner or native frame: tries [steps] one by one; the first one that shows an ad stays in [frame]. */
    fun frame(
        activity: Activity,
        frame: FrameLayout,
        format: AdFormat,
        type: String,
        steps: List<String> = AdGate.policy().let { if (AdGate.switchOn(format, it)) it.afterAdmob(format) else emptyList() },
        onAdMob: ((onFailed: () -> Unit) -> Unit)? = null,
        onNone: () -> Unit,
    ) {
        val policy = AdGate.policy()
        fun next(i: Int) {
            if (i >= steps.size || activity.isFinishing || activity.isDestroyed) { onNone(); return }
            val result = { shown: Boolean -> if (!shown) next(i + 1) }
            when (steps[i]) {
                "admob" -> if (onAdMob != null) onAdMob { next(i + 1) } else next(i + 1)
                "facebook" ->
                    if (format == AdFormat.BANNER) FacebookAds.showBanner(activity, frame, policy.facebookId(format), type, result)
                    else FacebookAds.showNative(activity, frame, policy.facebookId(format), type, result)
                "quiz" -> QuizAds.showImage(activity, frame, policy.quizImageFor(type), policy.quizPick(), type, result)
                else -> next(i + 1)
            }
        }
        next(0)
    }

    /**
     * A filled native ad for the LiveData native ads (Language, Onboarding): tries [steps] one by one; [onReady] gets the
     * [LoadedNative] (null when no network had an ad). [type] is "native_50" ... "native_300" or "native_full".
     */
    fun nativeView(
        activity: Activity,
        type: String,
        layoutRes: Int,
        steps: List<String> = AdGate.policy().let {
            val f = if (type == "native_full") AdFormat.NATIVE_FULL else AdFormat.NATIVE
            if (AdGate.switchOn(AdFormat.NATIVE, it)) it.afterAdmob(f) else emptyList()
        },
        onAdMob: ((onResult: (LoadedNative?) -> Unit) -> Unit)? = null,
        onReady: (LoadedNative?) -> Unit,
    ) {
        val policy = AdGate.policy()
        val format = if (type == "native_full") AdFormat.NATIVE_FULL else AdFormat.NATIVE
        fun next(i: Int) {
            if (i >= steps.size || activity.isFinishing || activity.isDestroyed) { onReady(null); return }
            when (steps[i]) {
                "admob" -> if (onAdMob != null) onAdMob { loaded -> if (loaded != null) onReady(loaded) else next(i + 1) } else next(i + 1)
                "facebook" -> FacebookAds.loadNative(activity, policy.facebookId(format), type, bindToActivity = false) { v, release ->
                    if (v != null) onReady(LoadedNative(null, layoutRes, v, release)) else next(i + 1)
                }
                "quiz" -> QuizAds.loadImageView(activity, policy.quizImageFor(type), policy.quizPick(), type) { v ->
                    if (v != null) onReady(LoadedNative(null, layoutRes, v, null)) else next(i + 1)
                }
                else -> next(i + 1)
            }
        }
        next(0)
    }

    /** Full-screen formats (inter, App Open, full native): tries [steps] one by one; [onDone] runs after the one that showed an ad closed, or when none did. */
    fun fullScreen(
        activity: Activity,
        format: AdFormat,
        steps: List<String> = AdGate.policy().let { if (AdGate.switchOn(format, it)) it.afterAdmob(format) else emptyList() },
        onAdMob: ((onFailed: () -> Unit) -> Unit)? = null,
        onDone: () -> Unit,
    ) {
        val policy = AdGate.policy()
        fun next(i: Int) {
            if (i >= steps.size || activity.isFinishing || activity.isDestroyed || AdKit.fullScreenShowing) { onDone(); return }
            val result = { shown: Boolean -> if (shown) onDone() else next(i + 1) }
            when (steps[i]) {
                "admob" -> if (onAdMob != null) onAdMob { next(i + 1) } else next(i + 1)
                "facebook" ->
                    if (format == AdFormat.NATIVE_FULL) FacebookAds.showNativeFull(activity, policy.facebookId(format), FULL_WAIT_MS, 1_500L, result)
                    else FacebookAds.showInterstitial(activity, format, policy.facebookId(format), FULL_WAIT_MS, result)
                "quiz" -> QuizAds.showWeb(activity, format, policy.quizPick(), FULL_WAIT_MS, true, result)
                else -> next(i + 1)
            }
        }
        next(0)
    }

    /** The height in dp of the banner / native [type], so a fallback ad fills the same space as AdMob. */
    fun heightDp(type: String): Int = when (type) {
        "banner" -> 50
        "banner_100", "native_100" -> 100
        "banner_250", "native_250" -> 250
        "native_50" -> 64
        "native_300" -> 292
        "native_full" -> 0
        "banner_adp", "banner_coll" -> 60
        else -> 200
    }
}
