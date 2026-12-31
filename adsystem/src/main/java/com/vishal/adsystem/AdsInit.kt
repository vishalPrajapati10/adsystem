package com.vishal.adsystem

import android.app.Activity
import android.app.Application
import androidx.annotation.LayoutRes
import com.google.android.gms.ads.MobileAds

/** The one place that starts the ads. App.onCreate calls AdsInit.init(this). */
object AdsInit {
    @JvmOverloads
    fun init(
        app: Application,
        isDebug: Boolean = AdsHost.detectDebug(app),
        disabledAppOpenActivities: List<Class<out Activity>> = emptyList(),
        configJson: String? = null,
        screenBannerKeys: Map<String, String> = emptyMap(),
        remoteConfigAdKey: String = "ad_remote_config",
        tracker: AdTracker? = null,
        @LayoutRes customNativeLayoutRes: Int = 0,
        @LayoutRes customNativeShimmerLayoutRes: Int = 0,
    ) {
        AdsHost.app = app
        AdsHost.isDebug = isDebug
        AdsHost.screenBannerKeys = screenBannerKeys
        AdsHost.remoteConfigAdKey = remoteConfigAdKey
        AdsHost.customNativeLayoutRes = customNativeLayoutRes
        AdsHost.customNativeShimmerLayoutRes = customNativeShimmerLayoutRes
        if (tracker != null) AdsHost.tracker = tracker
        MobileAds.initialize(app) {}
        FacebookAds.init(app)
        if (!configJson.isNullOrBlank()) {
            AdRemoteConfig.initialize(app, configJson)
        } else {
            AdRemoteConfig.initializeFromAssets(app)
        }
        AppOpenAds.start(app)
        disabledAppOpenActivities.forEach { AppOpenAds.disableWith(it) }
        app.registerActivityLifecycleCallbacks(AdsActivityCallbacks())
    }
}
