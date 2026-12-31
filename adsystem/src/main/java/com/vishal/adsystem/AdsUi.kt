package com.vishal.adsystem

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** One place that answers "may an ad show now?". Every ad entry point of the app goes through it. */
object AdsPolicy {
    /** True when the user bought the ad-free upgrade (the purchase screen sets it with [setAdFree]). */
    fun isAdFree(context: Context): Boolean = context.applicationContext.getSharedPreferences("ads_prefs", Context.MODE_PRIVATE).getBoolean("ad_free", false)

    fun setAdFree(context: Context, value: Boolean) = context.applicationContext.getSharedPreferences("ads_prefs", Context.MODE_PRIVATE).edit().putBoolean("ad_free", value).apply()

    /** Config switch "enableUaCheck": the ad is for users that came from an ad campaign only; off = everybody. */
    fun uaAllowed(enableUaCheck: Boolean): Boolean = !enableUaCheck || AdsPrefs.isPaidUser

    fun canShow(context: Context): Boolean =
        AdRemoteConfig.isInitialized() &&
            AdRemoteConfig.getInstance().adsShow &&
            !isAdFree(context) &&
            context.isNetworkConnected()
}

/** Ads of the normal screens: a bottom banner / native ad and the counted interstitial. */
object AdsUi {

    private val BANNER_TYPES = setOf("banner", "banner_100", "banner_250", "banner_adp", "banner_coll")
    private val NATIVE_TYPES = setOf("native", "native_50", "native_100", "native_200", "native_300", "native_cust")

    /**
     * Puts the bottom ad of the screen [screenKey] (its object in All_Screen of the ad config: "type" + "isEnable") under the whole
     * screen. Call right after setContentView.
     */
    fun installBottomAd(activity: AppCompatActivity, screenKey: String) {
        if (!AdRemoteConfig.isInitialized()) return
        val cfg = AdRemoteConfig.getInstance()
        val unit = cfg.unit(screenKey)
        val base = cfg.unit("bottom_default")
        val type = unit.type.ifEmpty { "banner_adp" }
        if (!unit.isEnable || (type !in BANNER_TYPES && type !in NATIVE_TYPES)) return
        val isNative = type.startsWith("native")
        if (!AdGate.switchOn(if (isNative) AdFormat.NATIVE else AdFormat.BANNER)) return
        val config = unit.copy(
            type = type,
            id = if (isNative) unit.nativeId.ifEmpty { base.nativeId } else unit.bannerId.ifEmpty { base.bannerId },
            reloadIntervalSeconds = unit.reloadIntervalSeconds ?: base.reloadIntervalSeconds,
        )
        if ((config.id.isBlank() && AdGate.policy().extras(if (isNative) AdFormat.NATIVE else AdFormat.BANNER).isEmpty()) || !AdsPolicy.canShow(activity)) return

        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val root = content.getChildAt(0) ?: return
        val lp = root.layoutParams
        content.removeViewAt(0)
        val wrapper = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        wrapper.addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val frame = FrameLayout(activity).apply {
            id = R.id.fr_banner
            visibility = View.GONE
            background = root.background?.constantState?.newDrawable()?.mutate()
        }
        wrapper.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(wrapper, 0, lp)
        var rootBottom = root.paddingBottom
        var inset = 0
        fun place() {
            val shown = frame.visibility == View.VISIBLE
            frame.setPadding(0, 0, 0, if (shown) inset else 0)
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, if (shown) 0 else rootBottom)
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(wrapper) { _, insets ->
            inset = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).bottom
            rootBottom = inset
            place()
            insets
        }
        var wasShown = false
        frame.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val s = v.visibility == View.VISIBLE
            if (s != wasShown) { wasShown = s; v.post { place() } }
        }
        val every = config.reloadIntervalSeconds ?: 0
        if (isNative && every > 0) ShowAds.show(activity, frame, type, true, true, every, config.id)
        else if (isNative) AdsManager.loadNativeBottom(activity, frame, config, type)
        else BannerController.attach(activity, config, R.id.fr_banner)
    }
}
