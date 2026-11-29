package com.iquintero.kavern.ui.grimmory

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.iquintero.kavern.R
import com.iquintero.kavern.core.storage.GrimmoryConfig
import com.iquintero.kavern.data.grimmory.GrimmoryServers
import com.iquintero.kavern.data.grimmory.OidcException
import com.iquintero.kavern.data.grimmory.OidcProblem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** What to tell the user about a single sign-on that did not work. */
internal fun OidcProblem.messageRes(): Int =
    when (this) {
        OidcProblem.InvalidAddress -> R.string.grimmory_sso_invalid_address
        OidcProblem.NotEnabled -> R.string.grimmory_sso_not_enabled
        OidcProblem.Unreachable -> R.string.grimmory_sso_unreachable
        OidcProblem.Denied -> R.string.grimmory_sso_denied
        OidcProblem.Expired -> R.string.grimmory_sso_expired
        OidcProblem.Rejected -> R.string.grimmory_sso_rejected
        OidcProblem.WrongUser -> R.string.grimmory_sso_wrong_user
    }

/**
 * Begins a single sign-on with the server of [config] and sends the user to the browser for it. The sign-in finishes when the
 * browser sends the user back (see [GrimmoryServers.oidcOutcome]). Returns what to tell the user if it could not be started, or
 * null once the browser is open.
 */
internal suspend fun beginSso(
    context: Context,
    grimmory: GrimmoryServers,
    config: GrimmoryConfig,
    expectUser: String? = null,
): Int? {
    val url =
        try {
            withContext(Dispatchers.IO) { grimmory.beginOidc(config, expectUser) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OidcException) {
            return e.problem.messageRes()
        } catch (_: IOException) {
            return R.string.grimmory_sso_unreachable
        }
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        null
    } catch (_: ActivityNotFoundException) {
        R.string.grimmory_sso_no_browser
    }
}
