package com.iquintero.kavern.ui.seriesdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.core.storage.KavitaProfile
import com.iquintero.kavern.core.util.formatBytes
import com.iquintero.kavern.data.download.DownloadPaths
import com.iquintero.kavern.ui.common.LoadingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** The files kept on this device for a series, as a tree that opens folder by folder. */
@Composable
internal fun DownloadTreeDialog(
    seriesId: Int,
    profile: KavitaProfile,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var nodes by remember { mutableStateOf<List<FileNode>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val expandedPaths = remember { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(seriesId, profile) {
        loading = true
        val root =
            withContext(Dispatchers.IO) {
                val dir = DownloadPaths.seriesDir(context.applicationContext, profile, seriesId)
                if (dir.exists()) buildFileTree(dir) else null
            }
        nodes = root?.let { listOf(it) } ?: emptyList()
        expandedPaths.clear()
        root?.let { expandedPaths[it.path] = true }
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(com.iquintero.kavern.R.string.series_detail_download_tree_title)) },
        text = {
            if (loading) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator()
                }
            } else if (nodes.isEmpty()) {
                Text(stringResource(com.iquintero.kavern.R.string.series_detail_download_tree_empty))
            } else {
                val expandedSnapshot = expandedPaths.toMap()
                val flatNodes =
                    remember(nodes, expandedSnapshot) {
                        flattenTree(nodes, expandedSnapshot)
                    }
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(flatNodes) { (node, depth) ->
                        val indent = (depth * 12).dp
                        val isExpanded = expandedPaths[node.path] == true
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = indent, top = 2.dp, bottom = 2.dp)
                                    .clickable(enabled = node.isDir) {
                                        expandedPaths[node.path] = !isExpanded
                                    },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (node.isDir) {
                                Icon(
                                    imageVector =
                                        if (isExpanded) {
                                            Icons.Filled.ExpandLess
                                        } else {
                                            Icons.Filled.ExpandMore
                                        },
                                    contentDescription = null,
                                )
                            } else {
                                Spacer(modifier = Modifier.width(24.dp))
                            }
                            Text(
                                text = node.name,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatBytes(node.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(com.iquintero.kavern.R.string.general_close))
            }
        },
    )
}

internal data class FileNode(
    val name: String,
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val children: List<FileNode> = emptyList(),
)

internal fun buildFileTree(root: File): FileNode {
    val children =
        if (root.isDirectory) {
            root
                .listFiles()
                ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.getDefault()) })
                ?.map { buildFileTree(it) }
                .orEmpty()
        } else {
            emptyList()
        }
    return FileNode(
        name = root.name,
        path = root.absolutePath,
        isDir = root.isDirectory,
        size = if (root.isFile) root.length() else children.sumOf { it.size },
        children = children,
    )
}

internal fun flattenTree(
    nodes: List<FileNode>,
    expanded: Map<String, Boolean>,
    depth: Int = 0,
    out: MutableList<Pair<FileNode, Int>> = mutableListOf(),
): List<Pair<FileNode, Int>> {
    nodes.forEach { node ->
        out.add(node to depth)
        if (node.isDir && expanded[node.path] == true) {
            flattenTree(node.children, expanded, depth + 1, out)
        }
    }
    return out
}
