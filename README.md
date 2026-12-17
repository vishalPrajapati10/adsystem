# AdSystem (`:adsystem`)

Reusable Android ads library module (`com.vishal.adsystem`) supporting AdMob, Meta Audience Network fallback, Quiz fallback, UMP GDPR consent, App Open ads, Banner/Adaptive/Collapsible banners, Native ads (`native_50`, `native_100`, `native_200`, `native_300`, `native_full`), Interstitial click-counting, and Rewarded ads.

## 1. Publish to GitHub + JitPack

Push this repository to `https://github.com/vishalPrajapati10/adsystem.git` and create a GitHub Release tag (for example `1.0.0`):

```bash
git init
git add .
git commit -m "Extract adsystem Android library module"
git branch -M main
git remote add origin https://github.com/vishalPrajapati10/adsystem.git
git push -u origin main
```

Then create a Release / Tag `1.0.0` on GitHub and build it at [jitpack.io](https://jitpack.io). `jitpack.yml` and `adsystem/build.gradle.kts` (`maven-publish`) are already configured to publish `:adsystem`.

## 2. Use in Any Android Project

### `settings.gradle.kts`
```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

### `app/build.gradle.kts`
```kotlin
android {
    defaultConfig {
        manifestPlaceholders["app_id"] = "ca-app-pub-xxxxxxxxxxxxxxxx~yyyyyyyyyy"
    }
}

dependencies {
    implementation("com.github.vishalPrajapati10:adsystem:1.0.0")
}
```

### `AndroidManifest.xml`
```xml
<meta-data
    android:name="com.google.android.gms.ads.APPLICATION_ID"
    android:value="${app_id}" />
```
Override `facebook_app_id` and `facebook_client_token` in your `strings.xml` if you use Meta Audience Network.

### `Application.onCreate()`
```kotlin
AdsInit.init(
    app = this,
    disabledAppOpenActivities = listOf(SplashActivity::class.java),
)
```
Optionally pass `configJson` (e.g. from Firebase Remote Config), `screenBannerKeys`, `remoteConfigAdKey`, and an `AdTracker` implementation. If no `configJson` is passed, `assets/ad_config.json` is loaded automatically.

### Show Ads Anywhere with Single Function Calls
```kotlin
// Banner / Native in a FrameLayout
showAd(this, binding.frBanner)                                 // adaptive banner
showAd(this, binding.frBanner, "banner_250")                   // 300x250 banner
showAd(this, binding.frAds, "native_200", refreshSeconds = 20) // auto-refreshing native ad
showAd(this, binding.frBanner, false)                          // hide & stop

// Automatic bottom ad from All_Screen config (call after setContentView)
AdsUi.installBottomAd(this, "Home_Screen")

// Full-screen ads
showInterAd(this) { openNext() }
showAppOpenAd(this) { openNext() }
showNativeFullAd(this) { openNext() }
showAdSequence(this, FullAd.INTER, FullAd.NATIVE_FULL) { openNext() }
showRewardAd(this, onRewarded = { giveReward() })

// Click-counted or forced interstitial listeners
button.setOnInterClickListener { openNext() }
premiumButton.setOnInterForceClickListener { openPremium() }
```
