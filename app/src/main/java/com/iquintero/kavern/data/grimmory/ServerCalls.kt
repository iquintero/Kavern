package com.iquintero.kavern.data.grimmory

import com.iquintero.kavern.core.network.forServerCa
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.KavitaConfig
import com.iquintero.kavern.core.storage.ServerConfig
import okhttp3.Call
import okhttp3.OkHttpClient

/** Calls to the server [config] points to: a Kavita server as it is, a Grimmory server through its sign-in. */
internal fun OkHttpClient.forServer(
    config: ServerConfig,
    grimmory: GrimmoryServers,
): Call.Factory =
    when (config) {
        is GrimmoryConfig -> grimmory.callsFor(this, config)
        is KavitaConfig -> forServerCa(config)
    }
