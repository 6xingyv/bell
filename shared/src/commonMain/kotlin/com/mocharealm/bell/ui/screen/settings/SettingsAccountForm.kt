// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.utils.displayText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class SettingsAccountOperation(
    private val scope: CoroutineScope,
    private val errorMapper: MusicErrorMapper,
) {
    var running by mutableStateOf(false)
        private set

    var error by mutableStateOf<MusicError?>(null)
        private set

    private var job: Job? = null

    fun cancel() {
        job?.cancel()
    }

    fun clearError() {
        error = null
    }

    fun run(action: suspend () -> Unit) {
        if (running) return
        running = true
        error = null
        job = scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                this@SettingsAccountOperation.error = errorMapper.map(error)
            } finally {
                running = false
            }
        }
    }
}

@Composable
internal fun rememberSettingsAccountOperation(
    errorMapper: MusicErrorMapper
): SettingsAccountOperation {
    val scope = rememberCoroutineScope()
    return remember(scope, errorMapper) { SettingsAccountOperation(scope, errorMapper) }
}

@Composable
internal fun SettingsAccountForm(
    title: String,
    groupColor: Color,
    operation: SettingsAccountOperation,
    content: @Composable ColumnScope.() -> Unit,
) {
    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item {
            Column {
                SettingsGroup(groupColor) { content() }
                operation.error?.let { SettingsFooter(it.displayText()) }
            }
        }
    }
}
