// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.LyricsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shares a canonical lyrics cache with visible playback and its optional foreground prewarm. */
internal class AppleLyricsLoader(
    private val cache: AppleMediaLibrary,
    private val repository: LyricsRepository,
) {
    // Stripe instead of retaining a Mutex for every song the user has played.
    private val gates = Array(16) { Mutex() }

    suspend fun load(owner: Session, item: Item, allowNetwork: Boolean = true): LyricDocument {
        if (item.id.startsWith("apple-local:")) return LyricDocument()
        val key = owner.diskOwner() + "/" + item.id
        val gate = gates[(key.hashCode() and Int.MAX_VALUE) % gates.size]
        return gate.withLock {
            val cached = try {
                cache.readLyrics(owner, item.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // An unreadable optional cache should not hide existing audio.
            }
            if (cached != null) return@withLock cached
            if (!allowNetwork) return@withLock LyricDocument()
            val document = repository.lyrics(owner, item.id)
            try {
                cache.cacheLyrics(owner, item.id, document)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Storage errors must not discard a valid in-memory lyric document.
            }
            document
        }
    }

    /** Caller owns a foreground/account-scoped job and cancels it when either changes. */
    suspend fun prewarm(owner: Session, items: List<Item>, stillVisibleOnSameAccount: () -> Boolean) {
        for (item in items.asSequence().filter { it.type == "Audio" }
            .filterNot { it.id.startsWith("apple-local:") }.distinctBy { it.id }.take(2)
        ) {
            currentCoroutineContext().ensureActive()
            if (!stillVisibleOnSameAccount()) return
            try {
                load(owner, item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Optional warm-ups must not change playback state or publish an error row.
            }
        }
    }
}
