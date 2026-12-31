package com.vishal.adsystem

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.facebook.shimmer.ShimmerFrameLayout
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAdView

/**
 * Top-level helper – fills the ad into its fixed layout.
 */
fun populateNativeAdView(
    activity: Activity,
    loaded: LoadedNative,
    adPlaceHolder: FrameLayout,
    containerShimmerLoading: ShimmerFrameLayout,
) {
    containerShimmerLoading.stopShimmer()
    containerShimmerLoading.visibility = View.GONE
    adPlaceHolder.visibility = View.VISIBLE

    val height = if (loaded.layoutRes == R.layout.ads_layout_native_full) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
    loaded.fallbackView?.let { view ->
        (view.parent as? ViewGroup)?.removeView(view)
        adPlaceHolder.removeAllViews()
        adPlaceHolder.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { if (activity.isFinishing) loaded.destroy() }
        })
        return
    }
    val nativeAd = loaded.ad ?: return
    val adView = LayoutInflater.from(activity).inflate(loaded.layoutRes, null) as NativeAdView

    applyNativeColors(adView)
    bindNative(nativeAd, adView)
    adPlaceHolder.removeAllViews()
    adPlaceHolder.addView(adView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
    AdsHost.tracker.onAdEvent("ad_displayed", "native", loaded.unitId)
    (activity as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
        override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
            if (activity.isFinishing) nativeAd.destroy()
        }
    })
}

/** Puts the texts, icon, media and button of [ad] into the views of [adView] and registers the ad for clicks. */
private fun bindNative(ad: com.google.android.gms.ads.nativead.NativeAd, adView: NativeAdView) {
    adView.findViewById<MediaView>(R.id.ad_media)?.let { adView.mediaView = it }
    adView.findViewById<TextView>(R.id.ad_headline)?.let { it.text = ad.headline; adView.headlineView = it }
    adView.findViewById<TextView>(R.id.ad_body)?.let {
        adView.bodyView = it
        if (ad.body.isNullOrEmpty()) it.visibility = View.INVISIBLE else { it.visibility = View.VISIBLE; it.text = ad.body }
    }
    adView.findViewById<TextView>(R.id.ad_call_to_action)?.let {
        adView.callToActionView = it
        if (ad.callToAction.isNullOrEmpty()) it.visibility = View.INVISIBLE else { it.visibility = View.VISIBLE; it.text = ad.callToAction }
    }
    adView.findViewById<ImageView>(R.id.ad_app_icon)?.let {
        adView.iconView = it
        val icon = ad.icon
        if (icon == null) it.visibility = View.GONE else { it.setImageDrawable(icon.drawable); it.visibility = View.VISIBLE }
    }
    adView.findViewById<TextView>(R.id.ad_advertiser)?.let {
        adView.advertiserView = it
        if (ad.advertiser.isNullOrEmpty()) it.visibility = View.GONE else { it.text = ad.advertiser; it.visibility = View.VISIBLE }
    }
    adView.setNativeAd(ad)
}

private fun parseHex(value: String): Int? =
    value.trim().removePrefix("#").takeIf { it.isNotEmpty() }
        ?.let { runCatching { android.graphics.Color.parseColor("#$it") }.getOrNull() }

/** The "Ad" badge, CTA button, and native theme colours take the colours of the config; a missing or wrong colour keeps the layout's own. */
internal fun applyNativeColors(adView: View) {
    val config = runCatching { AdRemoteConfig.getInstance() }.getOrNull() ?: return
    parseHex(config.nativeAdLabelColor)?.let { color ->
        adView.findViewById<View>(R.id.ad_icon)?.takeIf { it.tag != "keepColor" }?.let {
            androidx.core.view.ViewCompat.setBackgroundTintList(it, android.content.res.ColorStateList.valueOf(color))
        }
    }
    parseHex(config.nativeAdButtonColor)?.let { color ->
        adView.findViewById<View>(R.id.ad_call_to_action)?.takeIf { it.tag != "keepColor" }?.let {
            androidx.core.view.ViewCompat.setBackgroundTintList(it, android.content.res.ColorStateList.valueOf(color))
        }
    }
    parseHex(config.nativeAdButtonTextColor)?.let { color ->
        adView.findViewById<TextView>(R.id.ad_call_to_action)?.takeIf { it.tag != "keepColor" }?.setTextColor(color)
    }
    parseHex(config.nativeAdBgColor)?.let { color ->
        adView.findViewById<View>(R.id.ad_container)?.takeIf { it.tag != "keepColor" }?.let { container ->
            val bg = container.background?.mutate()
            when {
                bg is android.graphics.drawable.GradientDrawable -> {
                    bg.setColor(color)
                    container.background = bg
                }
                bg != null -> androidx.core.view.ViewCompat.setBackgroundTintList(container, android.content.res.ColorStateList.valueOf(color))
                else -> container.setBackgroundColor(color)
            }
        }
    }
    parseHex(config.nativeAdTitleColor)?.let { color ->
        adView.findViewById<TextView>(R.id.ad_headline)?.takeIf { it.tag != "keepColor" }?.setTextColor(color)
    }
    parseHex(config.nativeAdBodyColor)?.let { color ->
        adView.findViewById<TextView>(R.id.ad_body)?.takeIf { it.tag != "keepColor" }?.setTextColor(color)
    }
    parseHex(config.nativeAdAdvertiserColor)?.let { color ->
        adView.findViewById<TextView>(R.id.ad_advertiser)?.takeIf { it.tag != "keepColor" }?.setTextColor(color)
    }
}
