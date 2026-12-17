package com.vishal.adsystem

import com.google.android.gms.ads.AdRequest

/**
 * One rule for "a load failed, try again?". A no-fill or a network dip is often gone a few seconds later (another auction,
 * network back), so every format retries a few times with a growing wait instead of giving up on the first answer.
 * It never hammers: the wait doubles (3 s, 6 s, 12 s ...) and only [MAX_RETRIES] extra requests are made per ad.
 */
object AdRetry {
    const val MAX_RETRIES = 2

    /** A wrong request (bad unit id, bad format) never gets better by asking again; everything else may. */
    fun worthRetrying(errorCode: Int): Boolean = errorCode != AdRequest.ERROR_CODE_INVALID_REQUEST

    /** Wait before retry number [attempt] (0 = the first retry): 3 s, 6 s, 12 s, capped at 30 s. */
    fun delayMs(attempt: Int, baseMs: Long = 3_000L): Long = (baseMs shl attempt.coerceIn(0, 4)).coerceAtMost(30_000L)

    fun canRetry(attempt: Int, errorCode: Int): Boolean = attempt < MAX_RETRIES && worthRetrying(errorCode)
}
