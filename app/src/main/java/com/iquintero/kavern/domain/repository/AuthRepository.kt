package com.iquintero.kavern.domain.repository

import com.iquintero.kavern.domain.model.AppConfig

interface AuthRepository {
    suspend fun configure(config: AppConfig): AppConfig
}

class KavitaConnectionException(
    val problem: Problem,
    val statusCode: Int? = null,
) : Exception() {
    enum class Problem { InvalidUrl, RejectedKey, Unreachable, Tls, UnexpectedResponse, RateLimited }
}
