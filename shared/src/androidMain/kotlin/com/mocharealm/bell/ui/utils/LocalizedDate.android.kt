// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import android.icu.text.DateFormat
import android.icu.util.GregorianCalendar
import android.icu.util.ULocale

internal actual fun formatLocalizedDate(year: Int, month: Int, day: Int): String {
    val calendar = GregorianCalendar(ULocale.getDefault()).apply {
        clear()
        set(year, month - 1, day, 12, 0, 0)
    }
    return DateFormat.getDateInstance(DateFormat.MEDIUM, ULocale.getDefault()).format(calendar.time)
}
