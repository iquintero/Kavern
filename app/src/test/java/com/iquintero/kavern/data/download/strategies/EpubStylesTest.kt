package com.iquintero.kavern.data.download.strategies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpubStylesTest {
    @Test
    fun `the style sheets a page links to are found, however the link is written`() {
        val html =
            """<head><link rel="stylesheet" type="text/css" href="api/v1/epub/7/file/f1.css">
            |<LINK HREF='/css/two.css' REL='stylesheet'/><link rel="icon" href="favicon.ico">
            |<link rel="stylesheet" href="api/v1/epub/7/file/f1.css"><link rel="alternate stylesheet" href="three.css"></head>
            """.trimMargin()
        assertEquals(listOf("api/v1/epub/7/file/f1.css", "/css/two.css", "three.css"), EpubStyles.links(html))
    }

    @Test
    fun `a page with no style sheets links to none`() {
        assertEquals(emptyList<String>(), EpubStyles.links("<p>Hello</p><link rel=\"icon\" href=\"x.ico\">"))
    }

    @Test
    fun `what a sheet asks for is resolved against the sheet, and data and fragment addresses are left alone`() {
        val css =
            """@font-face { src: url(r3.otf) }
            |body { background: url("../img/back.jpg") }
            |.dot { background: url( 'data:image/png;base64,AAAA' ) }
            |.ref { fill: url(#mask) } .abs { background: url(/images/top.png) } .again { src: url(r3.otf) }
            """.trimMargin()
        val assets = EpubStyles.assets(css, "https://books.test/api/v1/epub/7/file/f1.css")
        assertEquals(
            mapOf(
                "r3.otf" to "https://books.test/api/v1/epub/7/file/r3.otf",
                "../img/back.jpg" to "https://books.test/api/v1/epub/7/img/back.jpg",
                "/images/top.png" to "https://books.test/images/top.png",
            ),
            assets,
        )
    }

    @Test
    fun `a sheet is rewritten to name the files kept for it, and what was not kept stays as it was`() {
        val css = "@font-face { src: url(r3.otf) } body { background: url(\"missing.png\") } i { background: url(data:image/gif;base64,R0lG) }"
        val rewritten = EpubStyles.rewrite(css, mapOf("r3.otf" to "abc.otf"))
        assertEquals("@font-face { src: url(\"abc.otf\") } body { background: url(\"missing.png\") } i { background: url(data:image/gif;base64,R0lG) }", rewritten)
    }

    @Test
    fun `a book's own links are server-relative`() {
        assertEquals("https://books.test/api/v1/epub/7/file/r1.jpg", absoluteAssetUrl("api/v1/epub/7/file/r1.jpg", "https://books.test/"))
        assertEquals("https://books.test/api/v1/epub/7/file/r1.jpg", absoluteAssetUrl("/api/v1/epub/7/file/r1.jpg", "https://books.test"))
        assertNull(absoluteAssetUrl("images/relative.png", "https://books.test"))
        assertNull(absoluteAssetUrl("data:image/png;base64,AAAA", "https://books.test"))
    }
}
