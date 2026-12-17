package com.vishal.adsystem

import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Banner for one screen, with auto reload every `reloadIntervalSeconds`.
 * Put a FrameLayout (id fr_banner) in the screen and, in onCreate after setContentView:
 *
 *     BannerController.attach(this, AdRemoteConfig.banner_home, R.id.fr_banner)
 */
class BannerController private constructor(
    private val activity: AppCompatActivity,
    private val config: AdUnitConfig,
    private val container: FrameLayout?,
    private val isCollapse: Boolean,
) : DefaultLifecycleObserver {

    private var timeNeedReload = 0L
    private var handler: Handler? = null

    private val reloadRunnable: Runnable = object : Runnable {
        override fun run() {
            if (activity.isDestroyed || activity.isFinishing) return
            val reload = shouldReload()
            if (timeNeedReload < System.currentTimeMillis() && reload) load()
            if (reload) {
                handler?.removeCallbacks(this)
                handler?.postDelayed(this, CHECK_EVERY_MS)
            } else {
                cleanup()
            }
        }
    }

    private fun shouldShow(): Boolean =
        config.isEnable && !AdsPolicy.isAdFree(activity) && container != null

    private fun shouldReload(): Boolean = shouldShow() && (config.reloadIntervalSeconds ?: 0) > 0

    private fun load() {
        val frame = container
        if (!shouldShow() || frame == null) {
            timeNeedReload = 0
            frame?.visibility = View.GONE
            cleanup()
            return
        }
        frame.visibility = View.VISIBLE
        AdsManager.loadBanner(activity, config, frame, isCollapse)
        val interval = config.reloadIntervalSeconds ?: 0
        if (interval > 0) timeNeedReload = System.currentTimeMillis() + interval * 1000L
    }

    override fun onCreate(owner: LifecycleOwner) = load()

    override fun onResume(owner: LifecycleOwner) {
        if (shouldReload()) {
            if (handler == null) handler = Handler(Looper.getMainLooper())
            handler?.postDelayed(reloadRunnable, CHECK_EVERY_MS)
        } else {
            cleanup()
        }
    }

    override fun onPause(owner: LifecycleOwner) = cleanup()

    override fun onDestroy(owner: LifecycleOwner) = cleanup()

    private fun cleanup() {
        handler?.removeCallbacksAndMessages(null)
        handler = null
    }

    companion object {
        private const val CHECK_EVERY_MS = 2000L

        fun attach(
            activity: AppCompatActivity,
            config: AdUnitConfig,
            containerId: Int,
            isCollapse: Boolean = false,
        ) {
            val frame = activity.findViewById<FrameLayout>(containerId)
            activity.lifecycle.addObserver(BannerController(activity, config, frame, isCollapse))
        }
    }
}
