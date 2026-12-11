// SPDX-License-Identifier: GPL-3.0-or-later
package com.osfans.trime.ui.main.footprints

internal enum class WordbookViewMode { BROWSE, MANAGE }

internal fun wordbookViewMode(value: String?): WordbookViewMode = WordbookViewMode.entries.firstOrNull { it.name == value } ?: WordbookViewMode.BROWSE
