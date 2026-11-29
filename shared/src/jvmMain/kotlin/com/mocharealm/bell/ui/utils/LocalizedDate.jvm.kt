// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import com.ibm.icu.text.DateFormat
import com.ibm.icu.util.GregorianCalendar
import com.ibm.icu.util.ULocale

internal actual fun formatLocalizedDate(year: Int, month: Int, day: Int): String {
    val locale = ULocale.getDefault()
    val calendar = GregorianCalendar(locale).apply {
        clear()
        set(year, month - 1, day, 12, 0, 0)
    }
    return DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(calendar.time)
}
