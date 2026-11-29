package com.iquintero.kavern.ui.settings.screens

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import com.iquintero.kavern.core.network.isSameOrigin
import com.iquintero.kavern.core.network.readKavitaCaCertificate
import com.iquintero.kavern.core.storage.AppPreferences
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.core.storage.grimmoryLogin
import com.iquintero.kavern.core.storage.grimmoryPasswordSecret
import com.iquintero.kavern.core.storage.toGrimmory
import com.iquintero.kavern.core.storage.toStored
import com.iquintero.kavern.data.grimmory.OidcOutcome
import com.iquintero.kavern.domain.model.AppConfig
import com.iquintero.kavern.domain.repository.AuthRepository
import com.iquintero.kavern.domain.repository.KavitaConnectionException
import com.iquintero.kavern.domain.repository.KavitaConnectionException.Problem
import com.iquintero.kavern.ui.common.LocalSession
import com.iquintero.kavern.ui.grimmory.beginSso
import com.iquintero.kavern.ui.grimmory.messageRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun SettingsServerScreen(
    appPreferences: AppPreferences,
    authRepository: AuthRepository,
    onBack: () -> Unit,
) {
    SettingsServerScreen(
        configFlow = appPreferences.configFlow,
        authRepository = authRepository,
        onBack = onBack,
        onLogout = { appPreferences.clearAuth(clearServer = true) },
    )
}

@Composable
internal fun SettingsServerScreen(
    configFlow: Flow<AppConfig>,
    authRepository: AuthRepository,
    onBack: () -> Unit,
    onLogout: suspend () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    var serverUrl by remember { mutableStateOf("") }
    var savedServerUrl by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var grimmoryMode by remember { mutableStateOf(false) }
    var savedGrimmory by remember { mutableStateOf(false) }
    var grimmoryUser by remember { mutableStateOf("") }
    var grimmoryPassword by remember { mutableStateOf("") }
    var storedApiKey by remember { mutableStateOf("") }
    var imageApiKeyInput by remember { mutableStateOf("") }
    var storedImageApiKey by remember { mutableStateOf("") }
    var isConfigured by remember { mutableStateOf(false) }
    var isEditingApiKey by remember { mutableStateOf(false) }
    var isEditingImageApiKey by remember { mutableStateOf(false) }
    var showHttpWarning by remember { mutableStateOf(false) }
    var pendingConfig by remember { mutableStateOf<AppConfig?>(null) }
    var useHttps by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var caCertificate by remember { mutableStateOf<String?>(null) }
    var importingCertificate by remember { mutableStateOf(false) }
    var startingSso by remember { mutableStateOf(false) }
    var pendingSso by remember { mutableStateOf(false) }
    val busy = isSaving || importingCertificate || startingSso
    val session = LocalSession.current
    val signInRequired by LocalSession.current.app.grimmory.signInRequired
        .collectAsState()
    // A saved key is only a Kavita key when what is saved is a Kavita server; a Grimmory login is kept in the same place.
    val hasKavitaKey = isConfigured && !savedGrimmory && storedApiKey.isNotBlank()
    val certificatePicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                importingCertificate = true
                saveError = null
                scope.launch {
                    try {
                        caCertificate =
                            withContext(Dispatchers.IO) {
                                val input = requireNotNull(context.contentResolver.openInputStream(uri))
                                readKavitaCaCertificate(input)
                            }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        saveError = context.getString(R.string.settings_kavita_ca_invalid)
                    } finally {
                        importingCertificate = false
                    }
                }
            }
        }

    fun applyConfig(config: AppConfig) {
        serverUrl = config.serverUrl.withoutHttpScheme()
        savedServerUrl = config.serverUrl
        useHttps = !config.serverUrl.startsWith("http://", ignoreCase = true)
        storedApiKey = config.apiKey
        val grimmory = config.toGrimmory()
        grimmoryMode = grimmory != null
        savedGrimmory = grimmory != null
        grimmoryUser = grimmory?.username.orEmpty()
        grimmoryPassword = ""
        storedImageApiKey = config.imageApiKey
        caCertificate = config.caCertificate
        isConfigured = config.isConfigured
        isEditingApiKey = false
        apiKeyInput = ""
        isEditingImageApiKey = false
        imageApiKeyInput = ""
        showHttpWarning = false
        pendingConfig = null
        pendingSso = false
    }

    fun saveConfig(config: AppConfig) {
        isSaving = true
        scope.launch {
            try {
                applyConfig(authRepository.configure(config))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saveError = context.connectionErrorMessage(e, grimmoryMode)
                return@launch
            } finally {
                isSaving = false
            }
            snackbarHostState.showSnackbar(context.getString(R.string.settings_kavita_saved_toast))
        }
    }

    fun startSso(url: String) {
        startingSso = true
        scope.launch {
            val problem = beginSso(context, session.app.grimmory, GrimmoryConfig(url, "", 0, caCertificate = caCertificate.takeIf { useHttps }))
            startingSso = false
            saveError = problem?.let { context.getString(it) }
        }
    }

    // The browser has sent the user back from a single sign-on: what came of it is saved or told, whichever screen was waiting.
    LaunchedEffect(Unit) {
        session.app.grimmory.oidcOutcome.collect { outcome ->
            when (outcome) {
                is OidcOutcome.SignedIn -> {
                    session.app.grimmory.oidcOutcome.value = null
                    grimmoryMode = true
                    saveConfig(outcome.config.toStored())
                }
                is OidcOutcome.Failed -> {
                    session.app.grimmory.oidcOutcome.value = null
                    saveError = context.getString(outcome.problem.messageRes())
                }
                null -> Unit
            }
        }
    }

    LaunchedEffect(configFlow) {
        configFlow.collectLatest { applyConfig(it) }
    }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.Filled.ArrowBack, contentDescription = stringResource(R.string.general_back))
        }
        Text(stringResource(R.string.settings_item_server), style = MaterialTheme.typography.headlineSmall)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.settings_server_type), style = MaterialTheme.typography.titleSmall)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf(false to R.string.settings_server_type_kavita, true to R.string.settings_server_type_grimmory).forEachIndexed { index, (grimmory, label) ->
                    SegmentedButton(
                        selected = grimmoryMode == grimmory,
                        onClick = {
                            grimmoryMode = grimmory
                            saveError = null
                        },
                        enabled = !busy,
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) { Text(stringResource(label)) }
                }
            }
            Text(
                text = stringResource(if (grimmoryMode) R.string.settings_server_grimmory_help else R.string.settings_server_kavita_help),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = serverUrl,
                onValueChange = { new ->
                    val oldOrigin = "https://${serverUrl.withoutHttpScheme()}".toHttpUrlOrNull()
                    val newOrigin = "https://${new.withoutHttpScheme()}".toHttpUrlOrNull()
                    if (oldOrigin == null || newOrigin == null || !oldOrigin.isSameOrigin(newOrigin)) {
                        caCertificate = null
                    }
                    serverUrl = new
                },
                label = { Text(stringResource(R.string.settings_kavita_server)) },
                placeholder = { Text(if (grimmoryMode) "grimmory.myserver.com" else "kavita.myserver.com") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                singleLine = true,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(stringResource(R.string.settings_kavita_use_https))
                Switch(
                    checked = useHttps,
                    enabled = !busy,
                    onCheckedChange = { enabled ->
                        if (enabled) {
                            useHttps = true
                        } else {
                            pendingConfig = null
                            showHttpWarning = true
                        }
                    },
                )
            }
            if (grimmoryMode) {
                OutlinedTextField(
                    value = grimmoryUser,
                    onValueChange = { grimmoryUser = it },
                    label = { Text(stringResource(R.string.settings_grimmory_user)) },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = grimmoryPassword,
                    onValueChange = { grimmoryPassword = it },
                    label = { Text(stringResource(R.string.settings_grimmory_password)) },
                    placeholder = { if (isConfigured && savedGrimmory) Text(stringResource(R.string.settings_grimmory_password_kept)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedButton(
                    enabled = !busy && serverUrl.isNotBlank(),
                    onClick = {
                        focusManager.clearFocus()
                        saveError = null
                        val url = (if (useHttps) "https://" else "http://") + serverUrl.withoutHttpScheme()
                        if (useHttps) {
                            startSso(url)
                        } else {
                            pendingSso = true
                            showHttpWarning = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.settings_grimmory_sso)) }
                Text(stringResource(R.string.settings_grimmory_sso_help), style = MaterialTheme.typography.bodySmall)
            } else {
                OutlinedTextField(
                    value =
                        if (!isEditingApiKey && hasKavitaKey) {
                            "********"
                        } else {
                            apiKeyInput
                        },
                    onValueChange = { new ->
                        apiKeyInput = new
                        isEditingApiKey = true
                    },
                    label = { Text(stringResource(R.string.settings_kavita_api_key)) },
                    visualTransformation =
                        if (!isEditingApiKey && hasKavitaKey) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                    singleLine = true,
                    enabled = !busy,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focus ->
                                if (focus.isFocused && !isEditingApiKey) {
                                    apiKeyInput = ""
                                    isEditingApiKey = true
                                }
                            },
                )
                OutlinedTextField(
                    value =
                        if (!isEditingImageApiKey && hasKavitaKey && storedImageApiKey.isNotBlank()) {
                            "********"
                        } else {
                            imageApiKeyInput
                        },
                    onValueChange = { new ->
                        imageApiKeyInput = new
                        isEditingImageApiKey = true
                    },
                    label = { Text(stringResource(R.string.settings_kavita_image_api_key)) },
                    visualTransformation =
                        if (!isEditingImageApiKey && hasKavitaKey && storedImageApiKey.isNotBlank()) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                    singleLine = true,
                    enabled = !busy,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focus ->
                                if (focus.isFocused && !isEditingImageApiKey) {
                                    imageApiKeyInput = ""
                                    isEditingImageApiKey = true
                                }
                            },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        if (isConfigured) {
                            stringResource(
                                R.string.settings_server_status_in,
                                stringResource(if (savedGrimmory) R.string.settings_server_type_grimmory else R.string.settings_server_type_kavita),
                                savedServerUrl.withoutHttpScheme(),
                            )
                        } else {
                            stringResource(R.string.settings_server_status_out)
                        },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (isConfigured) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                onLogout()
                                applyConfig(AppConfig("", "", "", 0))
                                saveError = null
                                snackbarHostState.showSnackbar(context.getString(R.string.settings_kavita_logged_out))
                            }
                        },
                    ) {
                        Text(stringResource(R.string.settings_kavita_logout))
                    }
                }
            }
            if (signInRequired != null && grimmoryMode) {
                Text(
                    text = stringResource(R.string.settings_grimmory_sign_in_again),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            saveError?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Button(
                enabled = !busy,
                onClick = {
                    focusManager.clearFocus()
                    snackbarHostState.currentSnackbarData?.dismiss()
                    saveError = null
                    val host = serverUrl.withoutHttpScheme()
                    val url = (if (useHttps) "https://" else "http://") + host
                    val savedUrl = savedServerUrl.toHttpUrlOrNull()?.toString()?.removeSuffix("/")
                    val sameServer = savedUrl != null && savedUrl == url.toHttpUrlOrNull()?.toString()?.removeSuffix("/")
                    val apiKey =
                        if (grimmoryMode) {
                            val user = grimmoryUser.trim()
                            val signedInAsUser = savedGrimmory && sameServer && storedApiKey.grimmoryLogin()?.first == user
                            when {
                                user.isBlank() -> ""
                                // A typed password signs in once; it is not saved.
                                grimmoryPassword.isNotEmpty() -> grimmoryPasswordSecret(user, grimmoryPassword)
                                // With none, the sign-in that is already saved is kept.
                                signedInAsUser -> storedApiKey
                                else -> ""
                            }
                        } else {
                            apiKeyInput.trim().ifBlank { if (sameServer && hasKavitaKey) storedApiKey else "" }
                        }
                    if (host.isBlank() || apiKey.isBlank()) {
                        saveError = context.getString(if (grimmoryMode) R.string.settings_grimmory_login_toast else R.string.settings_kavita_login_toast)
                        return@Button
                    }
                    val imageKey =
                        if (grimmoryMode) {
                            apiKey
                        } else {
                            imageApiKeyInput.trim().ifBlank {
                                if (sameServer && apiKey == storedApiKey) storedImageApiKey.ifBlank { apiKey } else apiKey
                            }
                        }
                    val config = AppConfig(url, apiKey, imageKey, 0, caCertificate.takeIf { useHttps })
                    if (useHttps) {
                        saveConfig(config)
                    } else {
                        pendingConfig = config
                        showHttpWarning = true
                    }
                },
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(if (isSaving) R.string.settings_kavita_checking_connection else R.string.settings_kavita_button_login))
            }
            if (useHttps) {
                Text(
                    stringResource(
                        if (caCertificate == null) R.string.settings_kavita_ca_help else R.string.settings_kavita_ca_selected,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row {
                    TextButton(
                        enabled = !busy && "https://${serverUrl.withoutHttpScheme()}".toHttpUrlOrNull() != null,
                        onClick = { certificatePicker.launch(arrayOf("*/*")) },
                    ) {
                        Text(stringResource(R.string.settings_kavita_ca_import))
                    }
                    if (caCertificate != null) {
                        TextButton(enabled = !busy, onClick = { caCertificate = null }) {
                            Text(stringResource(R.string.settings_kavita_ca_remove))
                        }
                    }
                }
            }
        }
        SnackbarHost(hostState = snackbarHostState)
    }

    if (showHttpWarning) {
        AlertDialog(
            onDismissRequest = {
                showHttpWarning = false
                pendingConfig = null
                pendingSso = false
            },
            title = { Text(stringResource(R.string.settings_kavita_http_warning_title)) },
            text = { Text(stringResource(R.string.settings_kavita_http_warning_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        val config = pendingConfig
                        val sso = pendingSso
                        pendingConfig = null
                        pendingSso = false
                        showHttpWarning = false
                        useHttps = false
                        if (sso) startSso("http://" + serverUrl.withoutHttpScheme())
                        config?.let { saveConfig(it) }
                    },
                ) {
                    Text(stringResource(R.string.settings_kavita_http_warning_confirm))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showHttpWarning = false
                        pendingConfig = null
                        pendingSso = false
                    },
                ) {
                    Text(stringResource(R.string.general_cancel))
                }
            },
        )
    }
}

private val httpScheme = Regex("^https?://", RegexOption.IGNORE_CASE)

private fun String.withoutHttpScheme(): String = trim().replaceFirst(httpScheme, "").trimEnd('/')

private fun Context.connectionErrorMessage(
    error: Exception,
    grimmory: Boolean,
): String {
    val connectionError = error as? KavitaConnectionException
    return when (connectionError?.problem) {
        Problem.InvalidUrl -> getString(R.string.settings_kavita_invalid_url)
        Problem.RejectedKey -> getString(if (grimmory) R.string.settings_grimmory_rejected_login else R.string.settings_kavita_rejected_key)
        Problem.Unreachable -> getString(R.string.settings_kavita_unreachable)
        Problem.Tls -> getString(R.string.settings_kavita_tls_failed)
        Problem.RateLimited -> getString(R.string.settings_server_rate_limited)
        Problem.UnexpectedResponse ->
            connectionError.statusCode?.let { getString(R.string.settings_kavita_http_error, it) }
                ?: getString(R.string.settings_kavita_unexpected_response)
        null -> getString(R.string.settings_kavita_save_failed, getString(R.string.general_unknown_error))
    }
}
