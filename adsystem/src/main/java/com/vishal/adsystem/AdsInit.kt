package com.vishal.adsystem

import android.app.Activity
import android.app.Application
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
    ) {
        AdsHost.app = app
        AdsHost.isDebug = isDebug
        AdsHost.screenBannerKeys = screenBannerKeys
        AdsHost.remoteConfigAdKey = remoteConfigAdKey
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
