package com.vishal.adsystem

import org.json.JSONArray
import org.json.JSONObject

/**
 * The global ad rules of the config (top level of "normal_user" / "paid_user"). Every key is optional: a missing key or a value of
 * the wrong type takes the default, so an old or half-filled config never breaks the app.
 *
 * Networks: "admob", "facebook" (also "meta" / "fb") and "quiz". [chain] says which of them a format tries and in which order.
 */
data class AdPolicyConfig(
    val bannerEnabled: Boolean = true,
    val nativeEnabled: Boolean = true,
    val interstitialEnabled: Boolean = true,
    val appOpenEnabled: Boolean = true,
    val rewardedEnabled: Boolean = true,
    /** Least seconds between two resume App Open ads. */
    val appOpenCooldownSeconds: Int = 60,
    val appOpenMaxPerDay: Int = 5,
    /** Full-screen ads (inter, App Open, full native) per app session. 0 = no limit. */
    val maxAdsPerSession: Int = 10,
    val maxInterstitialPerDay: Int = 20,
    val rewardedCoinReward: Int = 10,
    /** Upper-case ISO country codes. Empty allow list = every country. */
    val countryList: List<String> = emptyList(),
    val excludedCountryList: List<String> = emptyList(),
    /**
     * "ad_excluded_country_list" (group "all") and "banner_" / "native_" / "inter_" / "app_open_excluded_country_list": per group a map
     * network -> country codes where that network does not show ("admob", "facebook" = meta, "quiz"; "*" = every network, from the plain array form).
     */
    val countryExclusions: Map<String, Map<String, List<String>>> = emptyMap(),
    /** "ad_priority": the networks that are always used, in order ("admob" is always first when listed). */
    val adPriority: List<String> = listOf("admob"),
    /** "ad_fallback": true = when the priority networks have no ad, the networks of [adFall] are tried too. false = [adFall] is ignored. */
    val adFallback: Boolean = false,
    /** "ad_fall": the fallback order, e.g. ["admob","facebook","quiz"] or ["admob","quiz"]. */
    val adFall: List<String> = listOf("admob", "facebook", "quiz"),
    /** Meta Audience Network placement ids ("common_fb_banner", "common_fb_native", "common_fb_inter", "common_fb_reward"). Blank = Facebook is off for that format. */
    val facebookIds: Map<String, String> = emptyMap(),
    /** "quiz": { "url": the web page (and "urls": more pages, one picked at random), "image": default landscape photo, "images": a photo per banner / native type, "placements": formats it may show in }. */
    val quizUrl: String = "",
    /** "quiz.urls": more quiz pages; one of them (and [quizUrl]) is picked at random each time a Quiz ad opens. */
    val quizUrls: List<String> = emptyList(),
    val quizImage: String = "",
    /** "quiz.images": a photo per banner / native type ("banner", "banner_100", "banner_250", "banner_adp", "native_50" ... "native_300"); [quizImage] is the one for a type without its own. */
    val quizImages: Map<String, List<String>> = emptyMap(),
    val quizPlacements: List<String> = ALL_PLACEMENTS,
) {
    private fun quizPages() = (listOf(quizUrl) + quizUrls).filter { it.startsWith("https://", true) }.distinct()

    /** A quiz page picked at random from "url" and "urls" ("" = none). */
    fun quizPick(): String = quizPages().randomOrNull().orEmpty()

    private fun groupOf(format: AdFormat?): String? = when (format) {
        AdFormat.BANNER -> "banner"; AdFormat.NATIVE, AdFormat.NATIVE_FULL -> "native"
        AdFormat.INTERSTITIAL -> "inter"; AdFormat.APP_OPEN -> "app_open"; else -> null
    }

    /** True when [network] must not show to [country] (upper case) for [format]: it is in the "all" list or in the list of the format. */
    private fun networkBlocked(country: String, network: String, format: AdFormat?): Boolean {
        if (country.isEmpty()) return false
        return listOfNotNull("all", groupOf(format)).any { g ->
            val m = countryExclusions[g].orEmpty()
            country in m["*"].orEmpty() || country in m[network].orEmpty()
        }
    }

    /**
     * True when [country] (ISO code, any case) may see ads of [format]: not in the plain exclude list, inside the allow list (when there is
     * one) and at least one network of the format is not excluded there. An unknown country passes unless an allow list exists.
     */
    fun countryAllowed(country: String?, format: AdFormat? = null): Boolean {
        val c = country?.trim()?.uppercase().orEmpty()
        if (c.isNotEmpty() && c in excludedCountryList) return false
        if (countryList.isNotEmpty() && c !in countryList) return false
        if (format != null && c.isNotEmpty() && countryExclusions.isNotEmpty()) {
            val base = baseChain(format)
            if (base.isNotEmpty() && base.all { networkBlocked(c, it, format) }) return false
        }
        return true
    }

    /**
     * The networks [format] tries, in exact config order: ad_priority, then ad_fall when ad_fallback is on, no repeats,
     * and only the ones that can really show there (a Facebook id for the format, a Quiz page, a Quiz photo for banner / native).
     */
    fun chain(format: AdFormat): List<String> {
        val country = countryProvider()?.trim()?.uppercase().orEmpty()
        return chainCache.getOrPut(format to country) { baseChain(format).filter { !networkBlocked(country, it, format) } }
    }

    /** The chain before the country exclusions, preserving the configured priority/fallback order. */
    private fun baseChain(format: AdFormat): List<String> {
        val names = (adPriority + if (adFallback) adFall else emptyList()).map(::normalizeNetwork).filter { it.isNotEmpty() }.distinct()
        return names.filter { available(it, format) }
    }

    private val chainCache = java.util.concurrent.ConcurrentHashMap<Pair<AdFormat, String>, List<String>>()

    /** The non-AdMob networks in the chain, in configured order. */
    fun extras(format: AdFormat): List<String> = chain(format).filter { it != "admob" }

    /** The networks that follow "admob" in the chain (or the full chain when "admob" is not present). */
    fun afterAdmob(format: AdFormat): List<String> {
        val c = chain(format)
        val idx = c.indexOf("admob")
        return if (idx >= 0) c.drop(idx + 1) else c
    }

    fun admobOn(format: AdFormat): Boolean = "admob" in chain(format)

    /** True when AdMob is the first network to try for [format]. */
    fun admobFirst(format: AdFormat): Boolean = chain(format).firstOrNull() == "admob"

    /** The Meta placement id for [format]; Facebook has no App Open ad, so App Open and the full native use the interstitial placement. */
    fun facebookId(format: AdFormat): String = when (format) {
        AdFormat.BANNER -> facebookIds["banner"]
        AdFormat.NATIVE -> facebookIds["native"]
        AdFormat.NATIVE_FULL -> facebookIds["native"]
        AdFormat.INTERSTITIAL, AdFormat.APP_OPEN -> facebookIds["interstitial"]
        AdFormat.REWARDED -> facebookIds["rewarded"]
    }.orEmpty()

    /** The Quiz photo for a banner / native [type]: its own one, else the default [quizImage]; "" = none (https only). */
    fun quizImageFor(type: String): String {
        val t = type.lowercase()
        val size = sizeKey(t)
        val own = listOf(t, "quiz_$size", size).firstNotNullOfOrNull { k -> quizImages[k]?.filter { it.startsWith("https://", true) }?.takeIf { it.isNotEmpty() } }?.random() ?: quizImage
        return own.takeIf { it.startsWith("https://", true) }.orEmpty()
    }

    /** One photo per size, shared by banner and native (config keys quiz_60, quiz_100, ...): "60" (banner, banner_adp, native_50), "100", "200" (native), "250", "300", "full". */
    private fun sizeKey(t: String): String = when (t) {
        "banner", "native_50", "banner_adp", "banner_coll" -> "60"
        "banner_100", "native_100" -> "100"
        "banner_250", "native_250" -> "250"
        "native", "native_200", "native_cust" -> "200"
        "native_300" -> "300"
        "native_full" -> "full"
        else -> t
    }

    private fun hasQuizImage() = quizImage.startsWith("https://", true) || quizImages.any { (k, v) -> k != "native_full" && k != "full" && k != "quiz_full" && v.any { it.startsWith("https://", true) } }

    private fun available(network: String, format: AdFormat): Boolean = when (network) {
        "admob" -> true
        "facebook" -> facebookId(format).isNotBlank()
        "quiz" -> quizPages().isNotEmpty() && format.key in quizPlacements &&
            (!(format == AdFormat.BANNER || format == AdFormat.NATIVE) || hasQuizImage()) && format != AdFormat.REWARDED
        else -> false
    }

    companion object {
        /** The country of the user (ISO code) for the per network exclude list; unit tests can replace it. */
        @Volatile var countryProvider: () -> String? = { runCatching { AdCountry.get(AdsHost.app) }.getOrNull() }

        val ALL_PLACEMENTS = listOf("banner", "native", "interstitial", "app_open", "native_full")

        fun normalizeNetwork(name: String): String = when (val n = name.trim().lowercase()) {
            "meta", "fb", "facebook" -> "facebook"
            "google", "admob" -> "admob"
            else -> n
        }

        /** The photos: quiz.banner { banner, banner_100, ... } and quiz.native { native_50, ... } (the old flat quiz.images still works). */
        private fun quizPhotos(quiz: JSONObject?): Map<String, List<String>> {
            val out = mutableMapOf<String, List<String>>()
            for (name in listOf("images", "banner", "native")) {
                val o = quiz?.optJSONObject(name) ?: continue
                for (k in o.keys()) {
                    val list = when (val v = o.opt(k)) {
                        is JSONArray -> (0 until v.length()).mapNotNull { i -> if (v.isNull(i)) null else v.optString(i, "").trim().takeIf { it.isNotEmpty() && it != "null" } }
                        is String -> listOf(v.trim()).filter { it.isNotEmpty() }
                        else -> emptyList()
                    }
                    if (list.isNotEmpty() || k.lowercase() !in out) out[k.lowercase()] = list
                }
            }
            return out
        }

        /** Reads the five exclude lists: each is {"admob":[..],"meta":[..],"quiz":[..]} or a plain array / "PK,US" for every network. */
        private fun exclusions(root: JSONObject): Map<String, Map<String, List<String>>> {
            fun codes(v: Any?): List<String> = when (v) {
                is JSONArray -> (0 until v.length()).mapNotNull { i -> if (v.isNull(i)) null else v.optString(i, "").trim().uppercase().takeIf { it.isNotEmpty() && it != "NULL" } }
                is String -> v.split(',', ';', ' ').map { it.trim().uppercase() }.filter { it.isNotEmpty() && it != "NULL" }
                else -> emptyList()
            }
            val out = mutableMapOf<String, Map<String, List<String>>>()
            for ((group, key) in listOf("all" to "ad_excluded_country_list", "banner" to "banner_excluded_country_list", "native" to "native_excluded_country_list",
                "inter" to "inter_excluded_country_list", "app_open" to "app_open_excluded_country_list")) {
                val m = when (val v = root.opt(key)) {
                    is JSONObject -> v.keys().asSequence().associate { normalizeNetwork(it) to codes(v.opt(it)) }
                    is JSONArray, is String -> if (group == "all") emptyMap() else mapOf("*" to codes(v))
                    else -> emptyMap()
                }.filterValues { it.isNotEmpty() }
                if (m.isNotEmpty()) out[group] = m
            }
            return out
        }

        private fun idOf(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k, "").trim()

        fun from(root: JSONObject): AdPolicyConfig {
            val d = AdPolicyConfig()
            fun bool(k: String, def: Boolean): Boolean = when (val v = root.opt(k)) {
                is Boolean -> v
                is Number -> v.toInt() != 0
                is String -> v.trim().lowercase().let { if (it == "true" || it == "1") true else if (it == "false" || it == "0") false else def }
                else -> def
            }
            fun int(k: String, def: Int, min: Int = 0) = if (root.has(k)) root.optInt(k, def).coerceAtLeast(min) else def
            fun clean(s: String?, upper: Boolean) = s?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { if (upper) it.uppercase() else it.lowercase() }
            fun strings(v: Any?, def: List<String>, upper: Boolean = false): List<String> = when (v) {
                is JSONArray -> (0 until v.length()).mapNotNull { i -> if (v.isNull(i)) null else clean(v.optString(i, ""), upper) }
                is String -> v.split(',', ';', ' ').mapNotNull { clean(it, upper) }
                else -> def
            }
            fun list(k: String, def: List<String>, upper: Boolean = false) = strings(root.opt(k), def, upper)
            val fbOld = root.optJSONObject("facebook_ids")
            val fb = mapOf("banner" to "common_fb_banner", "native" to "common_fb_native", "interstitial" to "common_fb_inter", "rewarded" to "common_fb_reward").mapNotNull { (k, key) ->
                (idOf(root, key).ifEmpty { fbOld?.let { idOf(it, k) }.orEmpty() }).takeIf { it.isNotEmpty() }?.let { k to it }
            }.toMap()
            val quiz = root.optJSONObject("quiz")
            return AdPolicyConfig(
                bannerEnabled = bool("banner_enabled", d.bannerEnabled),
                nativeEnabled = bool("native_enabled", d.nativeEnabled),
                interstitialEnabled = bool("interstitial_enabled", d.interstitialEnabled),
                appOpenEnabled = bool("app_open_enabled", d.appOpenEnabled),
                rewardedEnabled = bool("rewarded_enabled", d.rewardedEnabled),
                appOpenCooldownSeconds = int("app_open_cooldown_seconds", d.appOpenCooldownSeconds),
                appOpenMaxPerDay = int("app_open_max_per_day", d.appOpenMaxPerDay),
                maxAdsPerSession = int("max_ads_per_session", d.maxAdsPerSession),
                maxInterstitialPerDay = int("max_interstitial_per_day", d.maxInterstitialPerDay),
                rewardedCoinReward = int("rewarded_coin_reward", d.rewardedCoinReward),
                countryList = list("ad_country_list", d.countryList, upper = true),
                excludedCountryList = if (root.opt("ad_excluded_country_list") is JSONObject) d.excludedCountryList else list("ad_excluded_country_list", d.excludedCountryList, upper = true),
                countryExclusions = exclusions(root),
                adPriority = list("ad_priority", d.adPriority).ifEmpty { d.adPriority },
                adFallback = bool("ad_fallback", d.adFallback),
                adFall = list("ad_fall", d.adFall),
                facebookIds = fb,
                quizUrl = quiz?.optString("url", "")?.trim().orEmpty(),
                quizUrls = quiz?.let { q -> q.optJSONArray("urls")?.let { a -> (0 until a.length()).mapNotNull { i -> if (a.isNull(i)) null else a.optString(i, "").trim().takeIf { it.isNotEmpty() && it != "null" } } } }.orEmpty(),
                quizImage = quiz?.optString("image", "")?.trim().orEmpty(),
                quizImages = quizPhotos(quiz),
                quizPlacements = quiz?.let { strings(it.opt("placements"), d.quizPlacements) } ?: d.quizPlacements,
            )
        }
    }
}
