// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.usecase

import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull

class ManageServerConnections(
    private val account: AccountRepository,
    private val sessions: ActiveSessionRepository,
    private val beforeAddressChange: suspend () -> Unit = {},
    private val networkChanges: Flow<Unit> = emptyFlow(),
    private val foreground: StateFlow<Boolean> = MutableStateFlow(true),
    private val localPlaybackActive: Flow<Boolean> = flow { emit(false) },
) {
    val current = sessions.current
    val inactive = sessions.inactive

    suspend fun connect(saved: Session): Session =
        if (saved.addressAssist) firstAvailable(saved, saved.addresses)
        else validate(saved, saved.server)

    suspend fun addAddress(address: String) {
        val session = requireNotNull(current.value)
        val verified = validate(session, address)
        musicRequire(verified.server !in session.addresses, MusicErrorKind.InvalidArgument)
        update(
            session,
            session.copy(
                addresses = session.addresses + verified.server,
                serverId = verified.serverId,
            ),
        )
    }

    suspend fun selectAddress(address: String) {
        val session = requireNotNull(current.value)
        if (address != session.server && address in session.addresses)
            updateConnection(session, validate(session, address))
    }

    suspend fun removeAddress(address: String) {
        val session = requireNotNull(current.value)
        val remaining = session.addresses - address
        if (remaining.isEmpty() || remaining == session.addresses) return
        val connected =
            if (address == session.server) firstAvailable(session, remaining) else session
        updateConnection(session, connected.copy(addresses = remaining))
    }

    fun reorderAddresses(addresses: List<String>) {
        val session = current.value ?: return
        if (
            addresses.size == session.addresses.size &&
                addresses.toSet() == session.addresses.toSet() &&
                addresses != session.addresses
        )
            update(session, session.copy(addresses = addresses))
    }

    fun setAssist(enabled: Boolean) {
        val session = current.value ?: return
        if (session.addressAssist != enabled) update(session, session.copy(addressAssist = enabled))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun watch() {
        current
            .distinctUntilChangedBy { session ->
                session?.let {
                    AssistConfiguration(it.token, it.storageServer, it.addresses, it.addressAssist)
                }
            }
            .collectLatest { initial ->
                if (initial == null || !initial.addressAssist || initial.addresses.size < 2)
                    return@collectLatest
                val checks = combine(foreground, localPlaybackActive) { visible, active ->
                    when {
                        active -> 30_000L
                        visible -> 60_000L
                        else -> 300_000L
                    }
                }.distinctUntilChanged().transformLatest { interval ->
                    while (true) {
                        delay(interval)
                        emit(false)
                    }
                }
                var retry = false
                // Route changes still probe immediately; the fallback detects a server going
                // away without Android delivering a new network.
                merge(flow { emit(true) }, checks, networkChanges.map { true },
                    foreground.drop(1).filter { it }.map { false })
                    .conflate().collect { retryPreferred ->
                    val session = current.value ?: return@collect
                    if (
                        retryPreferred ||
                            retry ||
                            attempt { withTimeoutOrNull(5_000) { account.profile(session) } } ==
                                null
                    ) {
                        val connected = attempt { firstAvailable(session, session.addresses) }
                        retry =
                            connected == null ||
                                attempt { updateConnection(session, connected) } != true
                    }
                }
            }
    }

    private suspend fun firstAvailable(session: Session, addresses: List<String>): Session {
        var lastFailure: Exception? = null
        for (address in addresses) {
            try {
                return validate(session, address)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                lastFailure = failure
            }
        }
        throw lastFailure ?: IllegalArgumentException("No server addresses")
    }

    private suspend fun validate(session: Session, address: String): Session {
        val result = withTimeoutOrNull(5_000) { account.changeServerAddress(session, address) }
        musicRequire(result != null, MusicErrorKind.Timeout)
        currentCoroutineContext().ensureActive()
        return requireNotNull(result)
    }

    private fun update(expected: Session, updated: Session) {
        if (expected != updated && current.value == expected) sessions.setCurrent(updated)
    }

    private suspend fun updateConnection(expected: Session, updated: Session): Boolean {
        if (current.value != expected) return false
        if (updated.server != expected.server) beforeAddressChange()
        currentCoroutineContext().ensureActive()
        if (current.value != expected) return false
        update(expected, updated)
        return true
    }

    private suspend fun <T> attempt(action: suspend () -> T): T? =
        try {
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private data class AssistConfiguration(
        val token: String,
        val storageServer: String,
        val addresses: List<String>,
        val enabled: Boolean,
    )
}
