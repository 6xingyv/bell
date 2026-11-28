// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import android.content.res.Resources

internal actual fun systemLanguageTag(): String =
    Resources.getSystem().configuration.locales[0].toLanguageTag()
