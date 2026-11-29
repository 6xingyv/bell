// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.ui.LibraryDialog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class LibraryDialogStateHolder {
    private val mutableState = MutableStateFlow<LibraryDialog?>(null)
    val state = mutableState.asStateFlow()

    fun show(dialog: LibraryDialog?) {
        mutableState.value = dialog
    }
}
