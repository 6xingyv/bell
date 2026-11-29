// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.downloaded

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.defaultMusicError
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.NoLocalMediaLibrary
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DownloadState(
    val library: SavedLibrary? = null,
    val downloaded: Set<String> = emptySet(),
    val collections: Set<String> = emptySet(),
    val downloading: Set<String> = emptySet(),
    val mediaRevision: Int = 0,
    val error: MusicError? = null,
)

/** Holds the account-scoped download projection independently from catalog/detail state. */
class DownloadViewModel
internal constructor(
    private val activeSession: StateFlow<Session?>? = null,
    private val media: LocalMediaLibrary = NoLocalMediaLibrary,
    private val mapError: (Exception) -> MusicError = ::defaultMusicError,
    private val reportError: (MusicError) -> Unit = {},
) : FeatureViewModel<Nothing>() {
    private val mutableState = MutableStateFlow(DownloadState())
    val state = mutableState.asStateFlow()
    private val jobs = mutableMapOf<String, Job>()

    override fun accept(intent: Nothing) = when (intent) {}

    fun clearForAccountChange() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        mutableState.value = DownloadState()
    }

    fun download(item: Item, tracks: List<Item> = emptyList()) {
        if (jobs[item.id]?.isActive == true) return
        val session = activeSession?.value ?: return
        val ids = (tracks.map { it.id } + item.id).toSet()
        markDownloading(ids)
        jobs[item.id] = scope.launch {
            try {
                media.download(session, item, tracks)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (activeSession.value == session)
                    mapError(error).also {
                        setError(it)
                        reportError(it)
                    }
            } finally {
                if (activeSession.value == session)
                    finishDownloading(
                        ids,
                        media.downloaded(session),
                        media.downloadedCollections(session),
                    )
            }
        }
    }

    fun cancelDownload(item: Item): Job = scope.launch {
        jobs.remove(item.id)?.cancelAndJoin()
        activeSession?.value?.let { media.cancelDownload(it, item) }
    }

    fun removeDownload(item: Item): Job = scope.launch {
        val session = activeSession?.value ?: return@launch
        try {
            media.removeDownload(session, item)
            refreshOfflineNow()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (activeSession.value == session)
                mapError(error).also {
                    setError(it)
                    reportError(it)
                }
        }
    }

    fun refreshOffline(): Job = scope.launch { refreshOfflineNow() }

    private suspend fun refreshOfflineNow() {
        val session = activeSession?.value ?: return
        val catalog = media.offlineLibrary(session)
        if (activeSession.value == session)
            publish(catalog, media.downloaded(session), media.downloadedCollections(session))
    }

    fun markDownloading(ids: Set<String>) = mutableState.update {
        it.copy(downloading = it.downloading + ids, error = null)
    }

    fun finishDownloading(ids: Set<String>, downloaded: Set<String>, collections: Set<String>) =
        mutableState.update {
            it.copy(
                downloading = it.downloading - ids,
                downloaded = downloaded,
                collections = collections,
            )
        }

    fun publish(
        library: SavedLibrary?,
        downloaded: Set<String>,
        collections: Set<String>,
        revision: Int = state.value.mediaRevision,
    ) = mutableState.update {
        it.copy(
            library = library,
            downloaded = downloaded,
            collections = collections,
            mediaRevision = revision,
        )
    }

    fun applyRecovery(
        session: Session,
        library: SavedLibrary?,
        downloaded: Set<String>,
        collections: Set<String>,
    ) {
        if (activeSession?.value == session) publish(library, downloaded, collections)
    }

    fun setError(error: MusicError?) = mutableState.update { it.copy(error = error) }
}
