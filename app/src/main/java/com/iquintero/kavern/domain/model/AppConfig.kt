package com.iquintero.kavern.domain.model

/** What is saved of the server the app is set up for: one record for either kind of server. See `ServerConfig` for it as a type. */
data class AppConfig(
    val serverUrl: String,
    val apiKey: String,
    val imageApiKey: String,
    val userId: Int,
    val caCertificate: String? = null,
) {
    val isConfigured: Boolean
        get() = serverUrl.isNotBlank() && apiKey.isNotBlank()
}
