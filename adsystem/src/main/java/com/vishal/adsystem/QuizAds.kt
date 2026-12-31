package com.vishal.adsystem

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsCallback
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection
import androidx.browser.customtabs.CustomTabsSession
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.gms.ads.AdSize
import java.net.HttpURLConnection
import java.net.URL

/**
 * The optional Quiz fallback ad (config "quiz": url, image, placements). It is the last step of the ad chain, never a first choice.
 */
object QuizAds {
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : android.util.LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtLeast(4 * 1024 * 1024)) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    private fun alive(a: Activity) = !a.isFinishing && !a.isDestroyed

    fun showWeb(activity: Activity, format: AdFormat, url: String, @Suppress("UNUSED_PARAMETER") waitMs: Long, countIt: Boolean = true, onResult: (Boolean) -> Unit) {
        if (!openCustomTab(activity, format, url, countIt) { onResult(true) }) {
            onResult(false)
        }
    }

    private const val PRELOAD_MAX_AGE_MS = 20 * 60_000L
    private var preUrl: String? = null
    private var preAt = 0L
    private var customTabsClient: CustomTabsClient? = null
    private var customTabsSession: CustomTabsSession? = null
    private var serviceConnection: CustomTabsServiceConnection? = null

    private fun preFresh() = !preUrl.isNullOrBlank() && SystemClock.elapsedRealtime() - preAt < PRELOAD_MAX_AGE_MS

    fun preloadWeb(context: Context, url: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { preloadWeb(context, url) }; return }
        if (!url.startsWith("https://", true)) return
        preUrl = url
        preAt = SystemClock.elapsedRealtime()
        val app = context.applicationContext
        val session = customTabsSession
        if (session != null) {
            runCatching { session.mayLaunchUrl(Uri.parse(url), null, null) }
            return
        }
        if (serviceConnection != null) return
        val pkg = runCatching { CustomTabsClient.getPackageName(app, null) }.getOrNull() ?: return
        val conn = object : CustomTabsServiceConnection() {
            override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                customTabsClient = client
                runCatching { client.warmup(0L) }
                customTabsSession = client.newSession(CustomTabsCallback())?.also { s ->
                    preUrl?.let { u -> runCatching { s.mayLaunchUrl(Uri.parse(u), null, null) } }
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                customTabsClient = null
                customTabsSession = null
                serviceConnection = null
            }
        }
        serviceConnection = conn
        if (!runCatching { CustomTabsClient.bindCustomTabsService(app, pkg, conn) }.getOrDefault(false)) {
            serviceConnection = null
        }
    }

    fun showPreloadedWeb(activity: Activity, format: AdFormat, onClosed: () -> Unit): Boolean {
        val url = preUrl ?: return false
        if (!preFresh()) { preUrl = null; return false }
        if (!openCustomTab(activity, format, url, countIt = true, onClosed = onClosed)) return false
        preUrl = null
        return true
    }

    private fun openCustomTab(
        activity: Activity,
        format: AdFormat,
        url: String,
        countIt: Boolean,
        onClosed: () -> Unit,
    ): Boolean {
        if (!url.startsWith("https://", true) || !alive(activity) || AdKit.fullScreenShowing) return false
        AdsHost.tracker.onAdEvent("ad_request", "quiz_custom_tab", url.takeLast(12))

        val lifecycle = (activity as? LifecycleOwner)?.lifecycle
        var done = false
        var paused = false
        var observer: DefaultLifecycleObserver? = null
        val launchGuard = Runnable {
            if (!paused && !done) {
                done = true
                observer?.let { lifecycle?.removeObserver(it) }
                AdKit.fullScreenShowing = false
                onClosed()
            }
        }
        fun finish() {
            if (done) return
            done = true
            main.removeCallbacks(launchGuard)
            observer?.let { lifecycle?.removeObserver(it) }
            AdKit.fullScreenShowing = false
            AdsHost.tracker.onAdEvent("ad_closed", "quiz_custom_tab", url.takeLast(12))
            onClosed()
        }

        if (lifecycle != null) {
            val obs = object : DefaultLifecycleObserver {
                override fun onPause(owner: LifecycleOwner) { paused = true; main.removeCallbacks(launchGuard) }
                override fun onResume(owner: LifecycleOwner) { if (paused) finish() }
                override fun onDestroy(owner: LifecycleOwner) { finish() }
            }
            observer = obs
            lifecycle.addObserver(obs)
        }

        val builder = CustomTabsIntent.Builder(customTabsSession)
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        resolveToolbarColor(activity)?.let {
            builder.setDefaultColorSchemeParams(CustomTabColorSchemeParams.Builder().setToolbarColor(it).build())
        }
        val customTabsIntent = builder.build()

        AdKit.fullScreenShowing = true
        AdCounters.markExternalLeave()
        return try {
            customTabsIntent.launchUrl(activity, Uri.parse(url))
            AdsHost.tracker.onAdEvent("ad_loaded", "quiz_custom_tab", url.takeLast(12))
            AdsHost.tracker.onAdEvent("ad_displayed", "quiz_custom_tab", url.takeLast(12))
            if (countIt) AdGate.recordShown(activity, format)
            if (lifecycle != null) main.postDelayed(launchGuard, 2_500L)
            else { AdKit.fullScreenShowing = false; onClosed() }
            true
        } catch (e: Exception) {
            AdsHost.tracker.onAdEvent("ad_failed", "quiz_custom_tab", url.takeLast(12), e.javaClass.simpleName)
            main.removeCallbacks(launchGuard)
            observer?.let { lifecycle?.removeObserver(it) }
            AdKit.fullScreenShowing = false
            false
        }
    }

    private fun resolveToolbarColor(activity: Activity): Int? {
        val tv = TypedValue()
        val attrId = activity.resources.getIdentifier("colorSurface", "attr", activity.packageName)
            .takeIf { it != 0 } ?: androidx.appcompat.R.attr.colorPrimary
        return if (activity.theme.resolveAttribute(attrId, tv, true)) tv.data else null
    }

    fun showImage(activity: Activity, frame: FrameLayout, imageUrl: String, pageUrl: String, type: String, onResult: (Boolean) -> Unit) {
        loadImageView(activity, imageUrl, pageUrl, type) { view ->
            if (view == null) { onResult(false); return@loadImageView }
            for (i in 0 until frame.childCount) {
                val child = frame.getChildAt(i)
                (child as? com.facebook.shimmer.ShimmerFrameLayout)?.stopShimmer()
                (child as? com.google.android.gms.ads.AdView)?.destroy()
                (child as? com.facebook.ads.AdView)?.destroy()
            }
            (frame.getTag(R.id.ad_media) as? com.google.android.gms.ads.nativead.NativeAd)?.destroy()
            frame.setTag(R.id.ad_media, null)
            view.setTag(R.id.fr_banner, if (type.startsWith("banner")) "banner_loaded" else "ad_loaded")
            frame.removeAllViews()
            frame.addView(view)
            frame.visibility = View.VISIBLE
            AdsHost.tracker.onAdEvent("ad_displayed", "quiz_image", imageUrl.takeLast(12))
            onResult(true)
        }
    }

    fun loadImageView(activity: Activity, imageUrl: String, pageUrl: String, type: String, onReady: (View?) -> Unit) {
        if (!imageUrl.startsWith("https://", true) || !alive(activity)) { onReady(null); return }
        AdsHost.tracker.onAdEvent("ad_request", "quiz_image", imageUrl.takeLast(12))
        cache.get(imageUrl)?.let {
            AdsHost.tracker.onAdEvent("ad_loaded", "quiz_image", imageUrl.takeLast(12))
            onReady(build(activity, it, pageUrl, type))
            return
        }
        Thread {
            val bitmap = runCatching { download(imageUrl, activity.resources.displayMetrics.widthPixels) }.getOrNull()
            main.post {
                if (bitmap == null) { AdsHost.tracker.onAdEvent("ad_failed", "quiz_image", imageUrl.takeLast(12), "download"); onReady(null) }
                else {
                    AdsHost.tracker.onAdEvent("ad_loaded", "quiz_image", imageUrl.takeLast(12))
                    cache.put(imageUrl, bitmap)
                    onReady(if (alive(activity)) build(activity, bitmap, pageUrl, type) else null)
                }
            }
        }.start()
    }

    private var tapBusy = false

    private fun layoutFor(type: String): Int = when (type) {
        "banner_100" -> R.layout.ads_quiz_banner_100
        "banner_250" -> R.layout.ads_quiz_banner_250
        "banner_adp", "banner_coll" -> R.layout.ads_quiz_banner_adp
        "native_50" -> R.layout.ads_quiz_native_50
        "native_100" -> R.layout.ads_quiz_native_100
        "native_300" -> R.layout.ads_quiz_native_300
        "native_full" -> R.layout.ads_quiz_native_full
        "native", "native_200", "native_cust" -> R.layout.ads_quiz_native_200
        else -> R.layout.ads_quiz_banner
    }

    private fun exactHeightDp(activity: Activity, type: String): Int = when (type) {
        "banner" -> 50
        "banner_100", "native_100" -> 100
        "banner_250", "native_250" -> 250
        "native_50" -> 64
        "native_300" -> 292
        "native_full" -> 0
        "banner_adp", "banner_coll" -> {
            val density = activity.resources.displayMetrics.density
            val widthDp = (activity.resources.displayMetrics.widthPixels / density).toInt().coerceAtLeast(1)
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(activity, widthDp).height.takeIf { it > 0 } ?: 60
        }
        else -> 200
    }

    private fun build(activity: Activity, bitmap: Bitmap, pageUrl: String, type: String): View {
        val root = activity.layoutInflater.inflate(layoutFor(type), null, false)
        val density = activity.resources.displayMetrics.density
        val hDp = exactHeightDp(activity, type)
        val heightPx = if (hDp > 0) (hDp * density).toInt() else ViewGroup.LayoutParams.MATCH_PARENT

        root.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
        root.findViewById<View>(R.id.quiz_container)?.let { container ->
            val lp = container.layoutParams
            lp.height = heightPx
            container.layoutParams = lp
            if (type.startsWith("native")) {
                val bgHex = runCatching { AdRemoteConfig.getInstance().nativeAdBgColor }.getOrNull().orEmpty()
                    .trim().removePrefix("#").takeIf { it.isNotEmpty() }
                    ?.let { runCatching { Color.parseColor("#$it") }.getOrNull() }
                if (bgHex != null && container.tag != "keepColor") {
                    val bg = container.background?.mutate()
                    if (bg is android.graphics.drawable.GradientDrawable) {
                        bg.setColor(bgHex)
                        container.background = bg
                    } else {
                        container.setBackgroundColor(bgHex)
                    }
                }
            }
        }
        root.findViewById<TextView>(R.id.quiz_badge)?.let { badge ->
            val labelColor = runCatching { AdRemoteConfig.getInstance().nativeAdLabelColor }.getOrNull().orEmpty()
                .trim().removePrefix("#").takeIf { it.isNotEmpty() }
                ?.let { runCatching { Color.parseColor("#$it") }.getOrNull() }
            if (labelColor != null) badge.backgroundTintList = ColorStateList.valueOf(labelColor)
        }
        root.findViewById<ImageView>(R.id.quiz_image)?.apply {
            setImageBitmap(bitmap)
            setOnClickListener {
                if (tapBusy) return@setOnClickListener
                tapBusy = true
                val host = AdsHost.currentActivity?.takeIf { alive(it) } ?: activity.takeIf { alive(it) }
                if (host == null) { tapBusy = false; return@setOnClickListener }
                showWeb(host, AdFormat.INTERSTITIAL, pageUrl, 8_000, countIt = false) { tapBusy = false }
            }
        }
        return root
    }

    private fun download(url: String, maxWidth: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5_000; c.readTimeout = 5_000
        try {
            if (c.responseCode != 200) return null
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 3 * 1024 * 1024) return null }
            }
            val bytes = out.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxWidth || bounds.outHeight / sample > 2048) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally { c.disconnect() }
    }
}
