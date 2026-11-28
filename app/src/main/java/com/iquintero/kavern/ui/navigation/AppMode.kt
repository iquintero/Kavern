package com.iquintero.kavern.ui.navigation

import com.iquintero.kavern.core.storage.AppConfig
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.core.storage.toServer

/**
 * Which kind of server the app is connected to. Each mode has its own screens, view models and data, so a feature for
 * one never has to be built around the other.
 */
enum class AppMode {
    Kavita,
    Grimmory,
    ;

    companion object {
        /** The mode for a server; with none set up yet, Kavita, where the setup screen is. */
        fun of(server: ServerConfig?): AppMode = if (server is GrimmoryConfig) Grimmory else Kavita

        fun of(config: AppConfig): AppMode = of(config.toServer())
    }
}
