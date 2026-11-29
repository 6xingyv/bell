// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album.composables

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal actual fun musicOverviewText(value: String): String {
    val kit = javax.swing.text.html.HTMLEditorKit()
    val document = kit.createDefaultDocument()
    kit.read(java.io.StringReader(musicOverviewHtml(value)), document, 0)
    return document.getText(0, document.length).trim()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun AlbumOverviewSheet(
    title: String,
    overview: String,
    visible: Boolean,
    dismiss: () -> Unit,
) {
    if (visible)
        ModalBottomSheet(onDismissRequest = dismiss) {
            Text(title, Modifier.padding(20.dp), style = MaterialTheme.typography.titleLarge)
            val text = remember(overview) { musicOverviewText(overview) }
            Text(
                text,
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
}
