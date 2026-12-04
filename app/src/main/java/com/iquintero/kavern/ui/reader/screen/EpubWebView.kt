package com.iquintero.kavern.ui.reader.screen

import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.iquintero.kavern.R
import com.iquintero.kavern.core.logging.LoggingManager
import com.iquintero.kavern.core.storage.ReaderThemeMode
import com.iquintero.kavern.core.storage.ServerConfig
import com.iquintero.kavern.ui.common.LocalSession
import com.iquintero.kavern.ui.reader.model.ReaderFontOption
import com.iquintero.kavern.ui.reader.model.fontFaceCss
import com.iquintero.kavern.ui.theme.LocalEinkMode
import kotlin.math.abs

internal const val PAGED_TAP_ZONE = 0.3f

/** Touches this close to a screen edge are left to the system back gesture. */
private const val MIN_GESTURE_EDGE_DP = 24
private const val PAGED_DRAG_COMMIT = 0.25f
internal const val PAGED_LEAVE_MS = 120L
internal const val PAGED_LOAD_TIMEOUT_MS = 3000L
private const val PAGED_ENTER_FALLBACK_MS = 3000L

/** Tells the paged script how tall the WebView really is, and logs what the browser thinks, to compare the two. */
private fun reportPagedHeight(
    view: WebView,
    density: Float,
) {
    if (view.height <= 0) return
    val height = view.height / density
    view.evaluateJavascript("(window.__ik && window.__ik.setViewHeight($height));", null)
    val log = { label: String ->
        view.evaluateJavascript("(window.__ik ? window.__ik.diag() : null);") {
            LoggingManager.d("PagedReader", "$label webView=${view.width}x${view.height}px density=$density heightCss=$height js=$it")
        }
    }
    log("start")
    view.postDelayed({ log("after 3s") }, PAGED_DIAG_DELAY_MS)
}

private const val PAGED_DIAG_DELAY_MS = 3000L
private const val PAGED_HEIGHT_SETTLE_MS = 100L
private const val PAGED_ANCHOR_JS = "(window.__ik ? window.__ik.anchorToken() : null);"

@Suppress("LongParameterList")
@Composable
internal fun ReaderWebView(
    html: String,
    fontSize: Float,
    lineHeight: Float,
    paddingPx: Float,
    verticalPaddingPx: Float = 0f,
    fontOption: ReaderFontOption,
    textAlignCss: String,
    themeMode: ReaderThemeMode,
    config: ServerConfig?,
    fromOffline: Boolean,
    offlineAssetPaths: Set<String>,
    onToggleOverlay: () -> Unit,
    pendingScrollY: Int?,
    onConsumePendingScroll: () -> Unit = {},
    onWebViewReady: (WebView) -> Unit = {},
    onSwipeNext: () -> Unit = {},
    onSwipePrev: () -> Unit = {},
    pendingScrollId: String? = null,
    onConsumeScrollId: () -> Unit = {},
    onScrollIdle: (String?) -> Unit = {},
    paged: Boolean = false,
    animatePages: Boolean = true,
    openAtEnd: Boolean = false,
    onConsumeOpenAtEnd: () -> Unit = {},
    onPagedChanged: (Int, Int) -> Unit = { _, _ -> },
    insetTopPx: Int = 0,
    insetBottomPx: Int = 0,
    enterDirection: Int = 0,
    onConsumeEnter: () -> Unit = {},
    hasPrevPage: Boolean = false,
    hasNextPage: Boolean = false,
    onLookupWord: (String, String?) -> Unit = { _, _ -> },
) {
    if (html.isBlank()) return
    val context = LocalContext.current
    val session = LocalSession.current
    var loadedContent by remember { mutableStateOf<EpubWebContent?>(null) }
    val content =
        remember(context, html, config, fromOffline, offlineAssetPaths, paged) {
            EpubWebContent(context, html, config, { session.app.callsFor(KavitaWebResources.client, it) }, fromOffline, offlineAssetPaths)
        }
    val currentContent by rememberUpdatedState(content)
    val currentScrollY by rememberUpdatedState(pendingScrollY)
    val consumeScroll by rememberUpdatedState(onConsumePendingScroll)
    val currentScrollId by rememberUpdatedState(pendingScrollId)
    val consumeScrollId by rememberUpdatedState(onConsumeScrollId)
    val currentPaged by rememberUpdatedState(paged)
    val currentAnimatePages by rememberUpdatedState(animatePages)
    val currentOpenAtEnd by rememberUpdatedState(openAtEnd)
    val consumeOpenAtEnd by rememberUpdatedState(onConsumeOpenAtEnd)
    val currentOnPagedChanged by rememberUpdatedState(onPagedChanged)
    val currentEnter by rememberUpdatedState(enterDirection)
    val consumeEnter by rememberUpdatedState(onConsumeEnter)
    val currentHasPrev by rememberUpdatedState(hasPrevPage)
    val currentHasNext by rememberUpdatedState(hasNextPage)
    val currentSwipeNext by rememberUpdatedState(onSwipeNext)
    val currentSwipePrev by rememberUpdatedState(onSwipePrev)
    val currentLookup by rememberUpdatedState(onLookupWord)
    val fontFaceCss = fontOption.fontFaceCss().replace("file:///android_asset/fonts/", READER_FONT_URL)
    val (bgColor, textColor) = themeColorsFor(themeMode)
    val cssBlock =
        readerCss(
            ReaderCssSettings(
                fontFaceCss = fontFaceCss,
                fontFamily = fontOption.cssFamily,
                fontSize = fontSize,
                lineHeight = lineHeight,
                paddingPx = paddingPx,
                verticalPaddingPx = verticalPaddingPx,
                textAlignCss = textAlignCss,
                backgroundColor = bgColor,
                textColor = textColor,
                paged = paged,
                solidSelection = LocalEinkMode.current,
            ),
        )
    val styleJs =
        """
        (function() {
            var tag = document.querySelector('head > style#reader-style');
            var css = ${org.json.JSONObject.quote(cssBlock)};
            if (!tag || tag.textContent === css) return;
            tag.textContent = css;
            if (window.__ik) window.__ik.relayout();
        })();
        """.trimIndent()
    val currentStyle by rememberUpdatedState(styleJs)
    val scrollHandler = remember { Handler(Looper.getMainLooper()) }
    var scrollRunnable: Runnable? by remember { mutableStateOf(null) }
    // Shows the page if it never says it has settled; only the one for the page being loaded may run.
    val revealFallback = remember { arrayOfNulls<Runnable>(1) }

    val density = LocalDensity.current
    val nextPageLabel = stringResource(R.string.reader_next_page)
    val previousPageLabel = stringResource(R.string.reader_prev_page)
    val pageBackground = runCatching { Color(android.graphics.Color.parseColor(bgColor)) }.getOrDefault(Color.Transparent)
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .then(if (paged) Modifier.background(pageBackground) else Modifier),
    ) {
        AndroidView(
            // Paged mode keeps the page between the top and bottom bars so the bars never hide text.
            modifier =
                Modifier
                    .fillMaxSize()
                    .then(
                        if (paged) {
                            // Tap zones and swipes are WebView touch gestures, so give screen readers real actions.
                            Modifier
                                .semantics {
                                    customActions =
                                        listOf(
                                            CustomAccessibilityAction(nextPageLabel) {
                                                currentSwipeNext()
                                                true
                                            },
                                            CustomAccessibilityAction(previousPageLabel) {
                                                currentSwipePrev()
                                                true
                                            },
                                        )
                                }.padding(
                                    top = with(density) { (insetTopPx + verticalPaddingPx).coerceAtLeast(0f).toDp() },
                                    bottom = with(density) { (insetBottomPx + verticalPaddingPx).coerceAtLeast(0f).toDp() },
                                )
                        } else {
                            Modifier
                        },
                    ),
            factory = { context ->
                val swipeThreshold = 120
                val swipeVelocityThreshold = 200
                var tappedView: WebView? = null
                var dragging = false
                var flung = false
                // A tap that only dismisses a text selection, a long press that starts one, or a touch that starts in the
                // system back-gesture edge is not a page gesture.
                var selectingAtDown = false
                var longPressed = false
                var dragDx = 0f
                val density = context.resources.displayMetrics.density
                val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
                val gestureDetector =
                    GestureDetector(
                        context,
                        object : GestureDetector.SimpleOnGestureListener() {
                            override fun onLongPress(e: MotionEvent) {
                                longPressed = true
                            }

                            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                                if (selectingAtDown) return true
                                val width = tappedView?.width ?: 0
                                if (currentPaged && width > 0) {
                                    when {
                                        e.x < width * PAGED_TAP_ZONE -> currentSwipePrev()
                                        e.x > width * (1f - PAGED_TAP_ZONE) -> currentSwipeNext()
                                        else -> onToggleOverlay()
                                    }
                                } else {
                                    onToggleOverlay()
                                }
                                return true
                            }

                            override fun onFling(
                                e1: MotionEvent?,
                                e2: MotionEvent,
                                velocityX: Float,
                                velocityY: Float,
                            ): Boolean {
                                if (e1 == null || selectingAtDown || longPressed) return false
                                val diffX = e2.x - e1.x
                                val diffY = e2.y - e1.y
                                if (abs(diffX) > abs(diffY) &&
                                    abs(diffX) > swipeThreshold &&
                                    abs(velocityX) > swipeVelocityThreshold
                                ) {
                                    flung = true
                                    if (diffX < 0) currentSwipeNext() else currentSwipePrev()
                                    return true
                                }
                                return false
                            }

                            override fun onScroll(
                                e1: MotionEvent?,
                                e2: MotionEvent,
                                distanceX: Float,
                                distanceY: Float,
                            ): Boolean {
                                if (!currentPaged || e1 == null || selectingAtDown || longPressed) return false
                                val totalX = e2.x - e1.x
                                val totalY = e2.y - e1.y
                                if (!dragging && abs(totalX) > touchSlop * 2 && abs(totalX) > abs(totalY)) dragging = true
                                if (!dragging) return false
                                dragDx = totalX
                                if (currentAnimatePages) {
                                    tappedView?.evaluateJavascript(
                                        "(window.__ik && window.__ik.drag(${totalX / density}, $currentHasPrev, $currentHasNext));",
                                        null,
                                    )
                                }
                                return true
                            }
                        },
                    )
                SelectionWebView(context).apply {
                    tappedView = this
                    onDefine = { text, language -> currentLookup(text, language) }
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onPage(
                                current: Int,
                                total: Int,
                            ) {
                                post { currentOnPagedChanged(current, total) }
                            }

                            /** The page has stopped moving, so it can be shown. */
                            @JavascriptInterface
                            fun ready() {
                                post { alpha = 1f }
                            }
                        },
                        PAGED_BRIDGE_NAME,
                    )
                    configureEpubWebView({ currentContent }) { view ->
                        view.evaluateJavascript(currentStyle, null)
                        if (currentPaged) {
                            // The view was hidden while loading so the new page can slide in without a flash.
                            val enter = currentEnter
                            view.evaluateJavascript(pagedStartJs(currentScrollId, currentOpenAtEnd, enter, currentAnimatePages)) {
                                // A page turned to is shown at once so it can slide in; a page opened is shown when its fonts are in.
                                if (enter != 0) view.alpha = 1f else view.evaluateJavascript(readerSettledJs("if (window.__ik) window.__ik.relayout();"), null)
                            }
                            reportPagedHeight(view, density)
                            consumeEnter()
                            consumeScrollId()
                            consumeOpenAtEnd()
                            currentScrollY?.let { consumeScroll() }
                            return@configureEpubWebView
                        }
                        val place = currentScrollId?.let { epubScrollToElementJs(it) }
                        place?.let {
                            view.evaluateJavascript(it, null)
                            consumeScrollId()
                        }
                        view.evaluateJavascript(readerSettledJs(place), null)
                        currentScrollY?.let { y ->
                            view.post {
                                view.scrollTo(0, y)
                                view.postDelayed({ view.scrollTo(0, y) }, 50)
                            }
                            consumeScroll()
                        }
                    }
                    setOnTouchListener { view, event ->
                        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                            val gestureEdge =
                                maxOf(
                                    ViewCompat
                                        .getRootWindowInsets(view)
                                        ?.getInsets(WindowInsetsCompat.Type.systemGestures())
                                        ?.let { maxOf(it.left, it.right) } ?: 0,
                                    (MIN_GESTURE_EDGE_DP * density).toInt(),
                                )
                            val inGestureEdge = event.x < gestureEdge || event.x > view.width - gestureEdge
                            selectingAtDown = (view as? SelectionWebView)?.isSelecting == true || inGestureEdge
                            longPressed = false
                        }
                        gestureDetector.onTouchEvent(event)
                        val ended = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
                        if (currentPaged && ended) {
                            if (dragging && !flung) {
                                if (event.actionMasked == MotionEvent.ACTION_UP && abs(dragDx) > view.width * PAGED_DRAG_COMMIT) {
                                    if (dragDx < 0) currentSwipeNext() else currentSwipePrev()
                                } else {
                                    evaluateJavascript("(window.__ik && window.__ik.settle());", null)
                                }
                            }
                            dragging = false
                            flung = false
                            dragDx = 0f
                        }
                        // Always let the WebView see the touches so text can be selected. Paged mode's page is not
                        // scrollable by touch (see ik.start), so it will not move under the finger.
                        false
                    }
                    var heightReport: Runnable? = null
                    addOnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
                        if (currentPaged && bottom - top != oldBottom - oldTop) {
                            // A window that keeps changing size (system bars, rotation) can report dozens of heights a second,
                            // each one a script run on the main thread. Only the height it settles on is passed on.
                            heightReport?.let { view.removeCallbacks(it) }
                            heightReport = Runnable { reportPagedHeight(view as WebView, density) }.also { view.postDelayed(it, PAGED_HEIGHT_SETTLE_MS) }
                        }
                    }
                    setOnScrollChangeListener { _, _, _, _, _ ->
                        scrollRunnable?.let { scrollHandler.removeCallbacks(it) }
                        scrollRunnable =
                            Runnable {
                                val script = if (currentPaged) PAGED_ANCHOR_JS else EPUB_SCROLL_ANCHOR_JS
                                evaluateJavascript(script) { result ->
                                    val id = result?.let { org.json.JSONTokener(it).nextValue() as? String }
                                    onScrollIdle(id)
                                }
                            }
                        scrollHandler.postDelayed(scrollRunnable!!, 300)
                    }
                    onWebViewReady(this)
                }
            },
            update = { webView ->
                webView.setBackgroundColor(Color.Transparent.toArgb())
                // Paged mode moves the page itself; scrollbars would only flash during the slide.
                webView.isHorizontalScrollBarEnabled = !paged
                webView.isVerticalScrollBarEnabled = !paged
                if (loadedContent !== content) {
                    loadedContent = content
                    // A page is not shown while it loads, or the reader would see it at the top, then jumping to its place, then
                    // re-wrapping as fonts arrive. A page that is turned to slides in once positioned; one that is opened is
                    // shown when it has settled. Either way it is shown after a while whatever happens.
                    webView.alpha = 0f
                    revealFallback[0]?.let(webView::removeCallbacks)
                    revealFallback[0] = Runnable { webView.alpha = 1f }.also { webView.postDelayed(it, PAGED_ENTER_FALLBACK_MS) }
                    content.load(webView, cssBlock)
                } else {
                    webView.evaluateJavascript(styleJs, null)
                }
                if (paged) {
                    // Paged mode keeps its own horizontal position; a vertical scroll offset would reset it.
                    pendingScrollY?.let { onConsumePendingScroll() }
                } else if (content.isDocumentUrl(webView.url) && webView.progress == 100) {
                    pendingScrollY?.let { y ->
                        webView.post {
                            webView.scrollTo(0, y)
                        }
                        webView.postDelayed({ webView.scrollTo(0, y) }, 50)
                        onConsumePendingScroll()
                    }
                }
            },
            onRelease = { webView -> releaseEpubWebView(webView, scrollHandler, scrollRunnable) },
        )
    }
}

/**
 * Frees a reader WebView. `AndroidView` only detaches its view when it leaves the screen, so without this the page,
 * the script bridge and the pending scroll callback would stay alive holding the activity.
 */
internal fun releaseEpubWebView(
    view: WebView,
    handler: Handler,
    pendingScroll: Runnable?,
) {
    pendingScroll?.let(handler::removeCallbacks)
    view.stopLoading()
    view.removeJavascriptInterface(PAGED_BRIDGE_NAME)
    view.setOnTouchListener(null)
    view.destroy()
}
