package com.vishal.adsystem

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import com.facebook.shimmer.ShimmerFrameLayout

/**
 * Full-screen native ad page shown after an onboarding page when configured in Remote Config.
 * The host Activity should implement [OnboardingFullAdHost] to receive [OnboardingFullAdHost.onFullAdNext] and [OnboardingFullAdHost.onFullAdFailed].
 */
class OnboardingNativeFullFragment : Fragment() {

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.ads_fragment_onboarding_full, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val frame = view.findViewById<FrameLayout>(R.id.obFullAd)
        val close = view.findViewById<View>(R.id.obFullClose)
        val shimmer = frame.findViewById<ShimmerFrameLayout>(R.id.shimmer_native_full)
        close.setOnClickListener {
            AdsHost.tracker.onIconClick("onboarding_full_ad", "ob_full_close", "close")
            (activity as? OnboardingFullAdHost)?.onFullAdNext()
        }
        AdsManager.nativeAdOnBoardingFullLive.observe(viewLifecycleOwner) { ad ->
            if (ad == null) {
                close.visibility = View.INVISIBLE
                loaded = false
                (activity as? OnboardingFullAdHost)?.onFullAdFailed()
                return@observe
            }
            loaded = true
            handler.removeCallbacks(timeout)
            close.visibility = View.VISIBLE
            populateNativeAdView(requireActivity(), ad, frame, shimmer)
        }
    }

    private var loaded = false
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable {
        if (!loaded && isAdded) (activity as? OnboardingFullAdHost)?.onFullAdFailed()
    }

    override fun onResume() {
        super.onResume()
        if (!loaded) handler.postDelayed(timeout, WAIT_MS)
    }

    override fun onPause() {
        handler.removeCallbacks(timeout)
        super.onPause()
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
