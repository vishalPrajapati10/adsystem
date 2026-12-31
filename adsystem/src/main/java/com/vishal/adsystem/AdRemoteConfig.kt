package com.vishal.adsystem

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/** Every ad unit of the app, read from Firebase Remote Config or from assets/ad_config.json. */
data class AdRemoteConfig(
    val ads: Map<String, AdUnitConfig> = emptyMap(),
    val adsShow: Boolean = true,
    val nativeAdLabelColor: String = "",
    val nativeAdButtonColor: String = "",
    val nativeAdButtonTextColor: String = "",
    val nativeAdBgColor: String = "",
    val nativeAdTitleColor: String = "",
    val nativeAdBodyColor: String = "",
    val nativeAdAdvertiserColor: String = "",
    val onboardingContinueButtons: List<Boolean> = listOf(true, true, true, true),
    val onboardingFullscreenAfterPage: Int = 3,
    val onboardingPages: Int = 4,
    val privacyPolicyUrl: String = "",
    val interEveryClicks: Int = 3,
    val interMinGapSeconds: Int = 30,
    val policy: AdPolicyConfig = AdPolicyConfig(),
) {
    companion object {
        private const val FILE_NAME = "ad_config.json"

        @Volatile
        var userIsPaid: Boolean = false
            private set

        @Volatile
        private var instance: AdRemoteConfig? = null

        fun getInstance(): AdRemoteConfig = instance
            ?: throw IllegalStateException("AdRemoteConfig not initialized. Call initialize() first.")

        fun initialize(context: Context, json: String? = null) {
            synchronized(this) {
                instance = fromJsonOrAssets(context, json, FILE_NAME)
            }
            warnIfTestIdsInRelease()
        }

        private const val TEST_ID_MARK = "3940256099942544"

        private fun warnIfTestIdsInRelease() {
            if (AdsHost.isDebug) return
            val cfg = instance ?: return
            val bad = cfg.ads.values.any { u -> listOf(u.id, u.bannerId, u.nativeId).any { it.contains(TEST_ID_MARK) } }
            if (bad) {
                AdsHost.tracker.onEvent("ads_test_ids_in_release", "key" to AdsHost.remoteConfigAdKey)
                AdsHost.tracker.onNonFatal("Release build uses AdMob test ad ids; publish Remote Config key " + AdsHost.remoteConfigAdKey)
            }
        }

        fun initializeFromAssets(context: Context) {
            synchronized(this) {
                instance = fromAssets(context, FILE_NAME)
            }
        }

        fun isInitialized(): Boolean = instance != null

        fun reset() = synchronized(this) { instance = null }

        private fun fromAssets(context: Context, fileName: String): AdRemoteConfig =
            context.assets.open(fileName).use { parse(it.bufferedReader().readText()) }

        private fun fromJsonOrAssets(context: Context, json: String?, fileName: String): AdRemoteConfig {
            if (!json.isNullOrBlank()) {
                try {
                    return parse(json)
                } catch (_: Exception) {
                    // bad remote JSON: fall back to the asset
                }
            }
            return fromAssets(context, fileName)
        }

        private val LANGUAGE = mapOf(
            "Native_First_Open" to "1", "Native_First_Open_After_Tap" to "1_click",
            "Native_Next_Open" to "2", "Native_Next_Open_After_Tap" to "2_click",
        )
        private val LANGUAGE_SHORT = mapOf("Native" to listOf("1", "2"), "Native_After_Tap" to listOf("1_click", "2_click"))
        private val ONBOARDING_SHORT = mapOf(
            "Page1_Native" to listOf("1_1", "2_1"), "Page2_Native" to listOf("1_2", "2_2"), "Page3_Native" to listOf("1_3", "2_3"), "Page4_Native" to listOf("1_4", "2_4"),
            "Fullscreen_Native" to listOf("fullscreen_1_3", "fullscreen_2_3"),
        )
        private val ONBOARDING = mapOf(
            "Page1_Native_First_Open" to "1_1", "Page1_Native_Next_Open" to "2_1",
            "Page4_Native_First_Open" to "1_4", "Page4_Native_Next_Open" to "2_4",
            "Fullscreen_Native_First_Open" to "fullscreen_1_3", "Fullscreen_Native_Next_Open" to "fullscreen_2_3",
        )

        private fun forUser(root: JSONObject): JSONObject {
            fun block(name: String): JSONObject? = root.keys().asSequence().firstOrNull { it.equals(name, ignoreCase = true) }?.let { root.optJSONObject(it) }
            val normal = block("normal_user")
            val paidPart = block("paid_user")
            if (normal == null && paidPart == null) {
                userIsPaid = runCatching { AdsPrefs.isPaidUser }.getOrDefault(false)
                return root
            }
            val paid = when (root.optString("test_user_type")) {
                "paid" -> true
                "normal" -> false
                else -> runCatching { AdsPrefs.isPaidUser }.getOrDefault(false)
            }
            userIsPaid = paid
            val out = JSONObject()
            root.keys().forEach { k -> if (!k.equals("normal_user", true) && !k.equals("paid_user", true)) out.put(k, root.get(k)) }
            val first = if (paid) paidPart ?: normal else normal ?: paidPart
            val second = if (paid) normal else paidPart
            second?.let { merge(out, JSONObject(it.toString())) }
            first?.let { merge(out, JSONObject(it.toString())) }
            return out
        }

        private fun merge(into: JSONObject, from: JSONObject) {
            from.keys().forEach { k ->
                val v = from.get(k)
                val cur = into.opt(k)
                if (v is JSONObject && cur is JSONObject) merge(cur, v) else into.put(k, v)
            }
        }

        fun parse(json: String): AdRemoteConfig {
            val root = forUser(JSONObject(json))
            val map = LinkedHashMap<String, AdUnitConfig>()
            val screens = root.optJSONObject("All_Screen")
            if (screens == null) {
                root.keys().forEach { key -> root.optJSONObject(key)?.let { map[key] = readUnit(it) } }
                return AdRemoteConfig(map, adsShow = root.optBoolean("ads_show", true), policy = AdPolicyConfig.from(root))
            }
            val empty = AdUnitConfig(id = "", isEnable = false)
            val policy = AdPolicyConfig.from(root)
            fun common(key: String, format: AdFormat): AdUnitConfig = when (val v = root.opt(key)) {
                is String -> AdUnitConfig(id = v, isEnable = v.isNotBlank() || policy.extras(format).isNotEmpty())
                is JSONObject -> readUnit(v)
                else -> empty
            }
            val commonNative = common("common_native", AdFormat.NATIVE)
            val commonInter = common("common_inter", AdFormat.INTERSTITIAL)
            val legacy = screens.optJSONObject("Default_Ad_Ids")?.let(::readUnit) ?: empty
            val default = AdUnitConfig(
                id = "", isEnable = true,
                bannerId = root.optString("common_banner", "").ifEmpty { legacy.bannerId },
                nativeId = commonNative.id.ifEmpty { legacy.nativeId },
                reloadIntervalSeconds = if (root.has("banner_reload_seconds")) root.optInt("banner_reload_seconds") else legacy.reloadIntervalSeconds,
            )

            when (val ao = root.opt("app_open")) {
                is String -> map["open_resume"] = AdUnitConfig(id = ao, isEnable = ao.isNotBlank() || policy.extras(AdFormat.APP_OPEN).isNotEmpty())
                is JSONObject -> map["open_resume"] = readUnit(ao)
            }
            map["inter_count"] = commonInter
            map["reward"] = common("common_reward", AdFormat.REWARDED)
            map["bottom_default"] = default

            fun native(o: JSONObject) = readUnit(o).let { it.copy(id = it.id.ifEmpty { commonNative.id }, isEnable = it.isEnable && commonNative.isEnable) }
            fun nativeOf(v: Any?): AdUnitConfig? = when (v) {
                is Boolean -> AdUnitConfig(id = commonNative.id, isEnable = v && commonNative.isEnable)
                is JSONObject -> native(v)
                else -> null
            }
            var fullscreenUaCheck = true
            fun AdUnitConfig.withUa(unit: String) = if (unit.startsWith("fullscreen")) copy(enableUaCheck = fullscreenUaCheck) else this
            fun inter(o: JSONObject) = readUnit(o).let { it.copy(id = it.id.ifEmpty { commonInter.id }) }
            fun banner(o: JSONObject) = readUnit(o, true).let {
                it.copy(
                    id = it.id.ifEmpty { it.bannerId }.ifEmpty { default.bannerId },
                    nativeId = it.nativeId.ifEmpty { default.nativeId },
                    reloadIntervalSeconds = it.reloadIntervalSeconds ?: default.reloadIntervalSeconds,
                )
            }

            val screenBannerKeys = AdsHost.screenBannerKeys
            screens.keys().forEach { name ->
                val o = screens.optJSONObject(name) ?: return@forEach
                when (name) {
                    "Default_Ad_Ids" -> {}
                    "Splash_Screen" -> {
                        val splashOn = if (o.has("isEnable")) o.optBoolean("isEnable") else o.optBoolean("Interstitial", true)
                        map["splash_ad"] = AdUnitConfig(id = "", isEnable = splashOn, type = o.optString("Splash_Ad", "inter").lowercase(Locale.US))
                        val splashOpenId = o.optString("AppOpen_Id", "").ifEmpty { (root.opt("app_open") as? String).orEmpty() }
                        map["appopen_splash"] = AdUnitConfig(id = splashOpenId, isEnable = splashOn && (splashOpenId.isNotBlank() || policy.extras(AdFormat.APP_OPEN).isNotEmpty()))
                        when (val v = o.opt("Interstitial")) {
                            is JSONObject -> map["inter_splash"] = inter(v)
                            else -> map["inter_splash"] = AdUnitConfig(id = o.optString("Interstitial_Id", "").ifEmpty { commonInter.id }, isEnable = splashOn)
                        }
                        when (val v = o.opt("Banner")) {
                            is Boolean -> map["banner_splash"] = AdUnitConfig(
                                id = o.optString("Banner_Id", "").ifEmpty { default.bannerId }, isEnable = v, reloadIntervalSeconds = default.reloadIntervalSeconds,
                                type = AdSpec.parse(o.optString("type", "")).type,
                            )
                            is JSONObject -> map["banner_splash"] = banner(v)
                        }
                    }
                    "Home_Screen" -> map["banner_home"] = banner(o)
                    "Call_End_Screen" -> map["banner_call_end"] = banner(o)
                    in screenBannerKeys -> map[screenBannerKeys.getValue(name)] = banner(o)
                    "Language_Selection_Screen" -> {
                        val langSpec = AdSpec.parse(o.optString("type", ""))
                        map["language_type"] = AdUnitConfig(id = "", isEnable = langSpec.show, type = langSpec.type, reloadIntervalSeconds = langSpec.reloadSeconds)
                        map[name] = AdUnitConfig(id = "", isEnable = o.optBoolean("Native", true) && langSpec.show, type = langSpec.type.ifEmpty { "native_300" }, reloadIntervalSeconds = langSpec.reloadSeconds)
                        LANGUAGE_SHORT.forEach { (k, units) ->
                            if (o.has(k) || k == "Native") {
                                val v = if (o.has(k)) o.opt(k) else true
                                val cfg = if (v is Boolean) AdUnitConfig(id = o.optString(k + "_Id", "").ifEmpty { commonNative.id }, isEnable = v && commonNative.isEnable) else nativeOf(v)
                                cfg?.let { c -> units.forEach { unit -> map["native_language_$unit"] = c.copy(isEnable = c.isEnable && langSpec.show) } }
                            }
                        }
                        LANGUAGE.forEach { (k, unit) -> nativeOf(if (o.has("isEnable")) o.optBoolean("isEnable") else o.opt(k))?.let { map.putIfAbsent("native_language_$unit", it) } }
                    }
                    "Onboarding_Screen" -> {
                        fullscreenUaCheck = o.optBoolean("Fullscreen_UA_Check", true)
                        for (n in 1..4) {
                            val t = AdSpec.parse(o.optString("Page${n}_Type", "")).type
                            map["onboarding_type_$n"] = AdUnitConfig(id = "", isEnable = true, type = t)
                        }
                        ONBOARDING_SHORT.forEach { (k, units) ->
                            if (o.has(k)) {
                                val v = o.opt(k)
                                val cfg = if (v is Boolean) AdUnitConfig(id = o.optString(k + "_Id", "").ifEmpty { commonNative.id }, isEnable = v && commonNative.isEnable) else nativeOf(v)
                                cfg?.let { c -> units.forEach { unit -> map["native_onboarding_$unit"] = c.withUa(unit) } }
                            }
                        }
                        ONBOARDING.forEach { (k, unit) -> nativeOf(o.opt(k))?.let { map["native_onboarding_$unit"] = it.withUa(unit) } }
                        if (o.has("Get_Started_Interstitial")) {
                            map["inter_onboarding"] = AdUnitConfig(
                                id = o.optString("Get_Started_Interstitial_Id", "").ifEmpty { commonInter.id },
                                isEnable = o.optBoolean("Get_Started_Interstitial", false),
                            )
                        }
                    }
                    "Verify_Screen" -> {
                        map[name] = readUnit(o, true)
                        mapOf("Back_Interstitial" to "inter_verify_back", "Save_Interstitial" to "inter_verify_save").forEach { (k, unit) ->
                            map[unit] = AdUnitConfig(id = o.optString(k + "_Id", "").ifEmpty { commonInter.id }, isEnable = o.optBoolean(k, false))
                        }
                    }
                    else -> map[name] = banner(o)
                }
            }
            return AdRemoteConfig(
                map, root.optBoolean("ads_show", true),
                root.optString("Native_Ad_Label_Color", ""),
                root.optString("Native_Ad_Button_Color", ""),
                root.optString("Native_Ad_Button_Text_Color", ""),
                root.optString("Native_Ad_Bg_Color", "").ifEmpty { root.optString("Native_Ad_Theme_Color", "") },
                root.optString("Native_Ad_Title_Color", ""),
                root.optString("Native_Ad_Body_Color", ""),
                root.optString("Native_Ad_Advertiser_Color", ""),
                screens?.optJSONObject("Onboarding_Screen").let { ob ->
                    val all = ob?.optBoolean("Continue_Button", true) ?: true
                    (1..4).map { n -> ob?.optBoolean("Page${n}_Continue_Button", all) ?: true }
                },
                (screens?.optJSONObject("Onboarding_Screen")?.optInt("Fullscreen_After_Page", 3) ?: 3).coerceIn(0, 4),
                (screens?.optJSONObject("Onboarding_Screen")?.optInt("Pages", 4) ?: 4).coerceIn(1, 4),
                root.optString("privacy_policy_url", "").trim(),
                root.optInt("inter_every_n_clicks", 3).coerceAtLeast(0),
                root.optInt("inter_min_gap_seconds", 30).coerceAtLeast(0),
                policy,
            )
        }

        fun unitToJson(c: AdUnitConfig): String = JSONObject().apply {
            put("id", c.id)
            put("isEnable", c.isEnable)
            put("enable_ua_check", c.enableUaCheck)
            put("every_count", c.everyCount)
            c.reloadIntervalSeconds?.let { put("reloadIntervalSeconds", it) }
            if (c.type.isNotEmpty()) put("type", c.type)
            if (c.bannerId.isNotEmpty()) put("banner_id", c.bannerId)
            if (c.nativeId.isNotEmpty()) put("native_id", c.nativeId)
        }.toString()

        private fun readUnit(o: JSONObject, enableDefault: Boolean = false): AdUnitConfig {
            val spec = AdSpec.parse(o.optString("type", ""))
            return AdUnitConfig(
                id = o.optString("id", ""),
                isEnable = o.optBoolean("isEnable", enableDefault) && spec.show,
                enableUaCheck = o.optBoolean("enable_ua_check", false),
                everyCount = o.optInt("every_count", 5),
                reloadIntervalSeconds = spec.reloadSeconds
                    ?: if (!o.optBoolean("reloadEnable", true)) 0 else if (o.has("reloadIntervalSeconds")) o.optInt("reloadIntervalSeconds") else null,
                type = spec.type,
                bannerId = o.optString("banner_id", ""),
                nativeId = o.optString("native_id", ""),
            )
        }
    }

    private fun getAdUnit(key: String): AdUnitConfig {
        if (!adsShow) return AdUnitConfig(id = "", isEnable = false)
        return ads[key] ?: AdUnitConfig(id = "", isEnable = false)
    }

    val inter_splash: AdUnitConfig get() = getAdUnit("inter_splash")
    val inter_onboarding: AdUnitConfig get() = getAdUnit("inter_onboarding")
    val inter_count: AdUnitConfig get() = getAdUnit("inter_count")
    val reward: AdUnitConfig get() = getAdUnit("reward")
    fun unit(key: String): AdUnitConfig = getAdUnit(key)
    val banner_splash: AdUnitConfig get() = getAdUnit("banner_splash")
    val open_resume: AdUnitConfig get() = getAdUnit("open_resume")
    val native_language_1: AdUnitConfig get() = getAdUnit("native_language_1")
    val native_language_1_click: AdUnitConfig get() = getAdUnit("native_language_1_click")
    val native_language_2: AdUnitConfig get() = getAdUnit("native_language_2")
    val native_language_2_click: AdUnitConfig get() = getAdUnit("native_language_2_click")
    val native_onboarding_1_1: AdUnitConfig get() = getAdUnit("native_onboarding_1_1")
    val native_onboarding_2_1: AdUnitConfig get() = getAdUnit("native_onboarding_2_1")
    val native_onboarding_1_2: AdUnitConfig get() = getAdUnit("native_onboarding_1_2")
    val native_onboarding_2_2: AdUnitConfig get() = getAdUnit("native_onboarding_2_2")
    val native_onboarding_1_3: AdUnitConfig get() = getAdUnit("native_onboarding_1_3")
    val native_onboarding_2_3: AdUnitConfig get() = getAdUnit("native_onboarding_2_3")
    val native_onboarding_1_4: AdUnitConfig get() = getAdUnit("native_onboarding_1_4")
    val native_onboarding_2_4: AdUnitConfig get() = getAdUnit("native_onboarding_2_4")
    val native_onboarding_fullscreen_1_3: AdUnitConfig get() = getAdUnit("native_onboarding_fullscreen_1_3")
    val native_onboarding_fullscreen_2_3: AdUnitConfig get() = getAdUnit("native_onboarding_fullscreen_2_3")
    fun bannerUnit(key: String): AdUnitConfig = getAdUnit(key)
    val banner_home: AdUnitConfig get() = getAdUnit("banner_home")
    val banner_call_end: AdUnitConfig get() = getAdUnit("banner_call_end")
}
