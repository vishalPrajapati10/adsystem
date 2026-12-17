package com.vishal.adsystem

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * A click of a feature that must ALWAYS show an interstitial (no click count, no time gap):
 *
 *     btnPremiumFeature.setOnInterForceClickListener { openFeature() }
 */
fun View.setOnInterForceClickListener(action: (View) -> Unit) {
    setOnClickListener { v ->
        val activity = context.findActivity()
        if (activity == null) action(v) else AdsManager.showInterNow(activity) { action(v) }
    }
}

/**
 * A click that can show an interstitial. Use it in place of setOnClickListener wherever an ad should be possible:
 *
 *     button.setOnInterClickListener { openNextScreen() }
 */
fun View.setOnInterClickListener(action: (View) -> Unit) {
    setOnClickListener { v ->
        val activity = context.findActivity()
        if (activity == null) action(v) else AdsManager.onClick(activity) { action(v) }
    }
}
