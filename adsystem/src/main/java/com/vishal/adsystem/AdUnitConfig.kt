package com.vishal.adsystem

import androidx.annotation.Keep

@Keep
data class AdUnitConfig(
    val id: String,
    val isEnable: Boolean,
    val enableUaCheck: Boolean = false,
    /** inter_count only: the interstitial shows on every this-many taps / new screens. */
    val everyCount: Int = 5,
    val reloadIntervalSeconds: Int? = null,
    /** Bottom ad of a screen: "banner", "banner_100", "banner_250", "banner_adp", "banner_coll", "native", "native_50" / "_100" / "_200" / "_300" or "none" ("" = decided by the key prefix). */
    val type: String = "",
    val bannerId: String = "",
    val nativeId: String = "",
)

/**
 * The "type" of a screen in ad_config.json: `"type[,show[,refresh[,seconds]]]"`, every part after the type is optional.
 */
data class AdSpec(
    val type: String,
    val show: Boolean = true,
    /** null = not said: refresh only when [seconds] is given (or the config default). */
    val refresh: Boolean? = null,
    val seconds: Int = 0,
) {
    /** For AdUnitConfig.reloadIntervalSeconds: 0 = no refresh, N = every N seconds, null = not said (the config default applies). */
    val reloadSeconds: Int?
        get() = when {
            refresh == false -> 0
            seconds > 0 -> seconds
            refresh == true -> ShowAds.DEFAULT_REFRESH_SECONDS
            else -> null
        }

    companion object {
        fun parse(raw: String?): AdSpec {
            val parts = raw.orEmpty().split(',').map { it.trim() }
            return AdSpec(
                type = parts.getOrElse(0) { "" }.lowercase(),
                show = !parts.getOrElse(1) { "" }.equals("false", ignoreCase = true),
                refresh = parts.getOrElse(2) { "" }.lowercase().let { if (it == "true") true else if (it == "false") false else null },
                seconds = parts.getOrElse(3) { "" }.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            )
        }
    }
}
