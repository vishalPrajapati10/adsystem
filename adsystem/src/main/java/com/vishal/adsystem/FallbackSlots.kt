package com.vishal.adsystem

import android.app.Activity
import android.content.Context

/**
 * Preloaded Facebook / Quiz full-screen ads for the places that must never wait (click interstitial, onboarding Get Started, resume App Open):
 * they are filled in the background beside the AdMob slot, and used when AdMob has none ready, in the order of the config chain.
 */
object FallbackSlots {

    /** Starts loading the fallback ads of the interstitial chain. Safe to call any time (a ready or loading ad is left alone). */
    fun preload(context: Context, format: AdFormat = AdFormat.INTERSTITIAL) {
        val policy = AdGate.policy()
        if (!AdGate.switchOn(format, policy) || !AdsPolicy.canShow(context)) return
        for (step in policy.extras(format)) when (step) {
            "facebook" -> FacebookAds.preloadInterstitial(context, policy.facebookId(format))
            "quiz" -> QuizAds.preloadWeb(context, policy.quizPick())
        }
    }

    /** Shows the first ready ad in [AdPolicyConfig.chain] order; [onClosed] runs when it closes. false = none was ready (nothing happened). */
    fun show(
        activity: Activity,
        format: AdFormat,
        admobShow: (() -> Boolean)? = null,
        onClosed: () -> Unit,
    ): Boolean {
        val policy = AdGate.policy()
        if (!AdGate.switchOn(format, policy) || !AdsPolicy.canShow(activity)) return false
        for (step in policy.chain(format)) {
            val shown = when (step) {
                "admob" -> admobShow?.invoke() == true
                "facebook" -> FacebookAds.showPreloadedInterstitial(activity, format, onClosed)
                "quiz" -> QuizAds.showPreloadedWeb(activity, format, onClosed)
                else -> false
            }
            if (shown) return true
        }
        return false
    }
}
