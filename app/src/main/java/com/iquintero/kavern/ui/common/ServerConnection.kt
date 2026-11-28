package com.iquintero.kavern.ui.common

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import com.iquintero.kavern.R
import com.iquintero.kavern.core.network.ServerConnection
import com.iquintero.kavern.ui.theme.LocalEinkMode

/** The link to the server as it is now and as it changes, from the one place the app decides it. */
@Composable
fun rememberServerConnection(): ServerConnection {
    val connectivity = LocalSession.current.connectivity
    val connection by connectivity.state.collectAsState(initial = connectivity.current())
    return connection
}

/**
 * Cloud icon for top bars: done only once the server answered, pulsing while checking, plain when not
 * yet known, crossed out when the server cannot be used.
 */
@Composable
fun ServerConnectionIndicator(
    connection: ServerConnection,
    modifier: Modifier = Modifier,
) {
    // Only a check in progress pulses, and never on e-ink: a transition that always runs keeps redrawing the screen.
    val pulse =
        if (connection == ServerConnection.Checking && !LocalEinkMode.current) {
            val transition = rememberInfiniteTransition(label = "serverCheck")
            transition
                .animateFloat(
                    initialValue = PULSE_MIN_ALPHA,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(PULSE_MS), RepeatMode.Reverse),
                    label = "serverCheckAlpha",
                ).value
        } else {
            1f
        }
    val (icon, description) =
        when (connection) {
            ServerConnection.Connected -> Icons.Filled.CloudDone to stringResource(R.string.server_status_connected)
            ServerConnection.Checking -> Icons.Filled.Cloud to stringResource(R.string.server_status_checking)
            ServerConnection.Unknown -> Icons.Filled.Cloud to stringResource(R.string.server_status_unknown)
            ServerConnection.OfflineMode -> Icons.Filled.CloudOff to stringResource(R.string.server_status_offline_mode)
            ServerConnection.NoNetwork -> Icons.Filled.CloudOff to stringResource(R.string.server_status_no_network)
            ServerConnection.ServerUnreachable -> Icons.Filled.CloudOff to stringResource(R.string.server_status_unreachable)
        }
    Icon(
        imageVector = icon,
        contentDescription = description,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.alpha(pulse),
    )
}

private const val PULSE_MIN_ALPHA = 0.3f
private const val PULSE_MS = 700
