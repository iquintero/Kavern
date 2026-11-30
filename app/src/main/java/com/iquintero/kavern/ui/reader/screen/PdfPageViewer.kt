package com.iquintero.kavern.ui.reader.screen

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NavigateBefore
import androidx.compose.material.icons.filled.NavigateNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.iquintero.kavern.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max

@Composable
internal fun PdfPageViewer(
    pdfPath: String,
    currentPage: Int,
    rightToLeft: Boolean,
    onTap: () -> Unit,
    onPageChanged: (Int, Int) -> Unit,
) {
    val file = remember(pdfPath) { File(pdfPath) }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val targetWidthPx = remember(configuration.screenWidthDp) { with(density) { configuration.screenWidthDp.dp.roundToPx() } }
    val swipeThresholdPx = with(density) { 64.dp.toPx() }
    val onTapLatest by rememberUpdatedState(onTap)

    var pageIndex by remember { mutableStateOf(currentPage.coerceAtLeast(0)) }
    var pageCount by remember { mutableStateOf(0) }
    var imageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

    val rendererHolder = remember { mutableStateOf<Pair<PdfRenderer, ParcelFileDescriptor>?>(null) }

    LaunchedEffect(pdfPath) {
        rendererHolder.value?.let { (renderer, fd) ->
            renderer.close()
            fd.close()
        }
        if (file.exists()) {
            val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)
            rendererHolder.value = renderer to fd
            pageCount = renderer.pageCount
            pageIndex = pageIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        }
    }
    LaunchedEffect(currentPage) {
        pageIndex = currentPage.coerceAtLeast(0).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    }

    DisposableEffect(rendererHolder.value) {
        val current = rendererHolder.value
        onDispose {
            current?.let { (renderer, fd) ->
                renderer.close()
                fd.close()
            }
        }
    }

    // A renderer has one page open at a time, and a render that was replaced by a newer one is not stopped until it is done.
    val renderLock = remember { Mutex() }
    LaunchedEffect(pageIndex, rendererHolder.value) {
        val holder = rendererHolder.value ?: return@LaunchedEffect
        val (renderer, _) = holder
        if (renderer.pageCount == 0) return@LaunchedEffect
        val idx = pageIndex.coerceIn(0, renderer.pageCount - 1)
        renderLock.withLock {
            withContext(Dispatchers.IO) {
                renderer.openPage(idx).use { page ->
                    val scale = max(1f, targetWidthPx.toFloat() / page.width.toFloat())
                    val targetWidth = (page.width * scale).toInt().coerceAtLeast(1)
                    val targetHeight = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap =
                        Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    val matrix = Matrix().apply { setScale(scale, scale) }
                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    imageBitmap = bitmap.asImageBitmap()
                }
            }
        }
        onPageChanged(idx, renderer.pageCount)
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures(onTap = { onTapLatest() }) }
                    .pointerInput(pageCount, rightToLeft, swipeThresholdPx) {
                        var totalDrag = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { totalDrag = 0f },
                            onHorizontalDrag = { _, dragAmount -> totalDrag += dragAmount },
                            onDragEnd = {
                                if (abs(totalDrag) > swipeThresholdPx) {
                                    val forward = (totalDrag > 0) == rightToLeft
                                    val offset = if (forward) 1 else -1
                                    pageIndex = (pageIndex + offset).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                                }
                                totalDrag = 0f
                            },
                            onDragCancel = { totalDrag = 0f },
                        )
                    },
            contentAlignment = Alignment.Center,
        ) {
            when {
                imageBitmap != null -> {
                    val ratio = imageBitmap!!.width.toFloat() / imageBitmap!!.height.toFloat()
                    Image(
                        bitmap = imageBitmap!!,
                        contentDescription = stringResource(R.string.reader_page_description, pageIndex + 1, pageCount),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio.coerceAtLeast(0.1f))
                                .background(Color.White),
                        contentScale = ContentScale.FillWidth,
                    )
                }
                else -> {
                    CircularProgressIndicator()
                }
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    if (pageIndex > 0) {
                        pageIndex -= 1
                    }
                },
                enabled = pageIndex > 0,
            ) {
                Icon(Icons.Filled.NavigateBefore, contentDescription = stringResource(R.string.general_prev))
            }
            Text(
                text = "${pageIndex + 1} / ${pageCount.coerceAtLeast(1)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            IconButton(
                onClick = {
                    if (pageIndex < pageCount - 1) {
                        pageIndex += 1
                    }
                },
                enabled = pageIndex < pageCount - 1,
            ) {
                Icon(Icons.Filled.NavigateNext, contentDescription = stringResource(R.string.general_next))
            }
        }
    }
}
