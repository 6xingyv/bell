// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

enum class BellTransitionMode { Gapless, Crossfade, AutoMix }

class BellTransitionConfiguration internal constructor(
    val mode: BellTransitionMode,
    val crossfadeSeconds: Int,
    val available: Boolean,
)

class BellTransitionWithdrawal internal constructor(
    val id: Long,
    val generation: Long,
    val transportRevision: Long,
)

/** Only returned after the host observes the exact transition on the rendered native clock. */
class BellPromotedTransition internal constructor(
    val generation: Long,
    val transportRevision: Long,
    val entryId: Long,
)

class BellPreparedTransition internal constructor(
    val id: Long,
    val generation: Long,
    val transportRevision: Long,
    val entryId: Long,
    val item: BellItem,
    val mode: BellTransitionMode,
    val fadeDurationMs: Int,
    private val hints: IntArray?,
    val requiresSeekableSource: Boolean,
    private var request: ApplePlaybackRequest?,
    private val consume: () -> Boolean,
) {
    val cacheKey: String? = request?.cacheKey
    val hasHints: Boolean get() = hints != null
    fun hintAt(index: Int): Int = hints?.getOrNull(index) ?: 0

    /** Main-actor, one use only. Pass credentials directly into the native source call; never log. */
    fun withTransport(consumer: (String?, String?, String?, String?, String?, String?, String?) -> Unit): Boolean {
        val source = request ?: return false
        request = null
        if (!consume()) return false
        consumer(source.localPath, source.url.takeUnless { source.localPath != null }, source.headerName,
            source.headerValue, source.subsonic?.user, source.subsonic?.salt, source.subsonic?.token)
        return true
    }

    internal fun revoke() { request = null }
}
