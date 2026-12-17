package com.vishal.adsystem

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

/** GDPR / UMP consent step shown once before the first ad is requested (Google's User Messaging Platform, no extra library). */
class ConsentHandler(
    private val activity: Activity,
    private val onConsentFlowCompleted: (canPersonalized: Boolean) -> Unit,
) {
    private var handled = false
    private val timeoutHandler = Handler(Looper.getMainLooper())
    private val timeoutRunnable = Runnable { complete(true) }
    private val infoTimeoutRunnable = Runnable { complete(true) }

    private fun complete(canRequestAds: Boolean) {
        if (handled) return
        handled = true
        clear()
        if (canRequestAds) AdsPrefs.isConfirmConsent = true
        AdsHost.tracker.onConsentFlowComplete(canRequestAds)
        onConsentFlowCompleted(true)
    }

    /**
     * Every start: the stored UMP answer is used at once when it already allows ads (no wait), and refreshed in the background so
     * a changed rule shows the form next start. Only a first start, or a user whose answer is missing, waits for the form.
     */
    fun requestConsent() {
        handled = false
        val info = UserMessagingPlatform.getConsentInformation(activity)
        val params = ConsentRequestParameters.Builder().setTagForUnderAgeOfConsent(false).build()
        if (info.canRequestAds()) {
            complete(true)
            runCatching { info.requestConsentInfoUpdate(activity, params, {}, {}) }
            return
        }
        timeoutHandler.postDelayed(infoTimeoutRunnable, INFO_WAIT_MS)
        info.requestConsentInfoUpdate(
            activity, params,
            {
                timeoutHandler.removeCallbacks(infoTimeoutRunnable)
                timeoutHandler.postDelayed(timeoutRunnable, AdsConstants.DEFAULT_TIME_OUT_GDPR)
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { complete(info.canRequestAds()) }
            },
            { complete(true) },
        )
    }

    fun clear() {
        timeoutHandler.removeCallbacks(timeoutRunnable)
        timeoutHandler.removeCallbacks(infoTimeoutRunnable)
    }

    private companion object { const val INFO_WAIT_MS = 3_000L }
}
