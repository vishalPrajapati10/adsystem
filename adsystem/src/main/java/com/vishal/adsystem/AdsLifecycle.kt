package com.vishal.adsystem

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** Remembers which Activity is visible. */
class AdsActivityCallbacks : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) {
        AdsHost.currentActivity = activity
    }

    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        if (AdsHost.currentActivity == activity) AdsHost.currentActivity = null
    }
}
