// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle

private class RenderKey(plan: AutoMixHints) {
    val words = plan.wire()
    override fun equals(other: Any?) = other is RenderKey && words.contentEquals(other.words)
    override fun hashCode() = words.contentHashCode()

    fun before(other: RenderKey): Boolean {
        for (i in words.indices) if (words[i] != other.words[i]) return words[i] < other.words[i]
        return false
    }
}

internal fun rankTransitions(
    lead: Profile, next: Profile, candidates: List<AutoMixHints>, fallback: AutoMixHints,
    onScored: ((AutoMixHints) -> Unit)? = null,
): AutoMixHints {
    val evaluator = TransitionEvaluator(lead, next)
    val seen = hashSetOf<RenderKey>()
    var best = fallback
    var bestKey = RenderKey(fallback)
    var bestScore = Double.NEGATIVE_INFINITY

    fun consider(plan: AutoMixHints) {
        val key = RenderKey(plan)
        if (key in seen) return
        val score = evaluator.evaluate(plan) ?: return
        seen.add(key)
        onScored?.invoke(plan)
        if (score.total > bestScore || score.total == bestScore && key.before(bestKey)) {
            best = plan
            bestKey = key
            bestScore = score.total
        }
    }

    consider(fallback)
    for (plan in candidates) {
        consider(plan)
        // A bass exchange is another renderable envelope for the same
        // cues. Keep the original in the comparison as well.
        if (plan.mixStyle != MixStyle.Blend || plan.endMs - plan.outgoing.cueMs <= 1000 ||
            !lead.hasStemEnergy || !next.hasStemEnergy) continue
        val competing = (3..7).any {
            val t = (plan.endMs - plan.outgoing.cueMs) * it / 10000.0
            lead.strongStem(2, plan.outgoing.cueMs / 1000.0 + t) && next.strongStem(2, plan.incoming.cueMs / 1000.0 + t)
        }
        if (competing) consider(plan.copy(mixStyle = MixStyle.BassSwap))
    }
    return best
}
