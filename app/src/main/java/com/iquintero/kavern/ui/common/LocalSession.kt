package com.iquintero.kavern.ui.common

import androidx.compose.runtime.staticCompositionLocalOf
import com.iquintero.kavern.core.di.SessionContainer

/**
 * The signed-in account's container, for the screens that need what it holds: the connection, the database, the repositories.
 * It is provided once, where the screens start, and a screen reads it instead of building its own.
 */
val LocalSession =
    staticCompositionLocalOf<SessionContainer> { error("No session: screens are shown inside the app's container") }
