package com.iquintero.kavern.core.storage

import com.iquintero.kavern.core.network.grimmory.GrimmoryAccount
import com.iquintero.kavern.domain.model.AppConfig

/**
 * The server the app is connected to, as a type: what a Kavita server needs and what a Grimmory server needs are different
 * things, so code that works with one takes that one and cannot be handed the other.
 *
 * What is saved stays an [AppConfig], one record for either kind. [toServer] reads it as a server and [toStored] writes it
 * back, so nothing about what is saved on the device depends on this type.
 */
sealed interface ServerConfig {
    val serverUrl: String
    val caCertificate: String?
}

/** A Kavita server, which is reached with an API key. */
data class KavitaConfig(
    override val serverUrl: String,
    val apiKey: String,
    val imageApiKey: String,
    val userId: Int,
    override val caCertificate: String? = null,
) : ServerConfig {
    val isConfigured: Boolean get() = serverUrl.isNotBlank() && apiKey.isNotBlank()

    companion object {
        /** What there is before a Kavita server has been set up. */
        val None = KavitaConfig(serverUrl = "", apiKey = "", imageApiKey = "", userId = 0)
    }
}

/**
 * A Grimmory server, which is reached by signing in as [username]. The sign-in itself is a token kept apart; [password] is
 * only there for an older save, or for a sign-in being checked, and is never saved.
 */
data class GrimmoryConfig(
    override val serverUrl: String,
    val username: String,
    /** Stands in for the account number, which Grimmory does not give out; it tells the accounts of one server apart. */
    val accountId: Int,
    val password: String? = null,
    override val caCertificate: String? = null,
) : ServerConfig {
    internal val account: GrimmoryAccount get() = GrimmoryAccount(username, password)
}

/** The saved settings read as a server, or null when no server has been set up. */
fun AppConfig.toServer(): ServerConfig? {
    if (!isConfigured) return null
    GrimmoryAccount.decode(apiKey)?.let { account ->
        return GrimmoryConfig(serverUrl, account.username, userId, account.password, caCertificate)
    }
    return KavitaConfig(serverUrl, apiKey, imageApiKey, userId, caCertificate)
}

/** The Kavita server the saved settings point to, or [KavitaConfig.None] when they point to no server or to another kind. */
fun AppConfig.toKavita(): KavitaConfig = toServer() as? KavitaConfig ?: KavitaConfig.None

/** The Grimmory server the saved settings point to, if they do. */
fun AppConfig.toGrimmory(): GrimmoryConfig? = toServer() as? GrimmoryConfig

/** What is saved for this server. */
fun ServerConfig.toStored(): AppConfig =
    when (this) {
        is KavitaConfig -> AppConfig(serverUrl, apiKey, imageApiKey, userId, caCertificate)
        // The secret is the same in both key fields, as it was when a Grimmory sign-in was first saved.
        is GrimmoryConfig -> account.encode().let { secret -> AppConfig(serverUrl, secret, secret, accountId, caCertificate) }
    }
