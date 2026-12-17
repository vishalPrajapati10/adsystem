package com.vishal.adsystem

/**
 * Optional analytics / crash-reporting hook for the ad engine.
 * Implement and pass to [AdsInit.init] if you want ad events, revenue, and warnings logged to Firebase or another tracker.
 */
interface AdTracker {
    fun onAdImpression(platform: String, source: String, format: String, unitId: String, value: Double, currency: String) {}
    fun onAdEvent(stage: String, format: String, unitId: String, code: Any? = null) {}
    fun onEvent(name: String, vararg params: Pair<String, Any?>) {}
    fun onConsentFlowComplete(canPersonalized: Boolean) {}
    fun onIconClick(screenName: String, elementName: String, actionType: String) {}
    fun onNonFatal(message: String, error: Throwable? = null) {}
}

/** Optional host interface implemented by an Activity hosting [OnboardingNativeFullFragment]. */
interface OnboardingFullAdHost {
    fun onFullAdNext()
    fun onFullAdFailed()
}
