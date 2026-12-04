package com.iquintero.kavern.ui.reader.screen

import org.json.JSONObject

/** Returns the reading position of a scrolling (not paged) page: an `id("...")` expression or `idx:<n>` into `body *`. */
internal const val EPUB_SCROLL_ANCHOR_JS =
    """
(function() {
    var raw = Array.prototype.slice.call(document.querySelectorAll('body *'));
    var elems = [];
    for (var i = 0; i < raw.length; i++) {
        var el = raw[i];
        var tag = el.tagName.toLowerCase();
        if (tag === 'script' || tag === 'style' || tag === 'head' || tag === 'meta') continue;
        var rect = el.getBoundingClientRect();
        var hasText = (el.innerText || '').trim().length > 0;
        if (rect.height < 2 && !hasText) continue;
        elems.push(el);
    }
    if (elems.length === 0) return null;
    // The deepest element the top of the window is in and how far down it; between elements, the last one above it.
    var best = null;
    var above = null;
    for (var i = 0; i < elems.length; i++) {
        var r = elems[i].getBoundingClientRect();
        if (r.top > 1) break;
        above = elems[i];
        if (r.bottom > 0) best = elems[i];
    }
    best = best || above || elems[0];
    var rect = best.getBoundingClientRect();
    var frac = rect.height > 0 ? Math.max(0, Math.min(0.99, -rect.top / rect.height)) : 0;
    var suffix = frac > 0 ? '~' + frac.toFixed(4) : '';
    if (best.id) return 'id(\"' + best.id + '\")' + suffix;
    // The index is into every element of the body, as paged mode and epubScrollToElementJs count, not into the list above.
    return 'idx:' + raw.indexOf(best) + suffix;
})();
"""

/** The `~0.4231` that ends a saved position: how far down its element the reader was. */
private val WITHIN_ELEMENT = Regex("""~(0\.\d+)$""")

/** Scrolls to a position saved by [EPUB_SCROLL_ANCHOR_JS] or by paged mode. */
internal fun epubScrollToElementJs(token: String): String {
    val within = WITHIN_ELEMENT.find(token)
    val id = if (within != null) token.removeRange(within.range) else token
    val fraction = within?.groupValues?.get(1) ?: "0"
    val element =
        if (id.startsWith("idx:")) {
            val index = id.removePrefix("idx:").toIntOrNull() ?: -1
            "document.querySelectorAll('body *')[$index]"
        } else {
            val clean =
                id
                    .removePrefix("id(\"")
                    .removeSuffix("\")")
                    .removePrefix("id('")
                    .removeSuffix("')")
            "document.getElementById(${JSONObject.quote(clean)})"
        }
    return """
        (function() {
            var el = $element;
            if (el) window.scrollTo(0, el.getBoundingClientRect().top + window.pageYOffset + $fraction * el.getBoundingClientRect().height);
        })();
        """.trimIndent()
}

/**
 * Tells the app, through the script bridge, that the page has stopped moving: its fonts are loaded and its images have their size.
 * [restore] is run first (to put a scrolling page back at its place, which fonts and images may have moved), and a page that never
 * settles is given up on after [SETTLE_LIMIT_MS] so the reader is never left blank.
 */
internal fun readerSettledJs(restore: String?): String =
    """
    (function() {
        var done = false;
        function finish() {
            if (done) return;
            done = true;
            ${restore.orEmpty()}
            if (window.$PAGED_BRIDGE_NAME && window.$PAGED_BRIDGE_NAME.ready) window.$PAGED_BRIDGE_NAME.ready();
        }
        var waits = [document.fonts && document.fonts.ready ? document.fonts.ready : Promise.resolve()];
        Array.prototype.forEach.call(document.images, function(img) {
            if (!img.complete) waits.push(new Promise(function(done) { img.addEventListener('load', done); img.addEventListener('error', done); }));
        });
        Promise.all(waits).then(finish, finish);
        setTimeout(finish, $SETTLE_LIMIT_MS);
    })();
    """.trimIndent()

internal const val SETTLE_LIMIT_MS = 800
