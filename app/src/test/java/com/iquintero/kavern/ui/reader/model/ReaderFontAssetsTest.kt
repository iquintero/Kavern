package com.iquintero.kavern.ui.reader.model

import com.iquintero.kavern.ui.reader.screen.isReaderFontPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The fonts shipped in the app are the ones the reader offers: a font nobody can pick only makes the app bigger. */
class ReaderFontAssetsTest {
    private val fontsDir = File("src/main/assets/fonts")
    private val prefix = "file:///android_asset/fonts/"

    private fun referenced(): Set<String> =
        readerFontOptions
            .flatMap { option -> listOfNotNull(option.assetPath) + option.fontFaces.map { it.assetPath } }
            .map { it.removePrefix(prefix) }
            .toSet()

    private fun shipped(): Set<String> =
        fontsDir
            .walkTopDown()
            .filter { it.isFile && it.extension in setOf("ttf", "otf", "woff2") }
            .map { it.relativeTo(fontsDir).invariantSeparatorsPath }
            .toSet()

    @Test
    fun `every font the reader offers is in the app`() {
        assertTrue("the fonts directory is found from the module", fontsDir.isDirectory)
        assertEquals("offered but not shipped", emptySet<String>(), referenced() - shipped())
    }

    @Test
    fun `every font in the app is offered by the reader`() {
        assertEquals("shipped but never offered", emptySet<String>(), shipped() - referenced())
    }

    @Test
    fun `the reader serves its fonts and nothing else from the assets`() {
        assertTrue(isReaderFontPath("Literata/Literata-Variable.woff2"))
        assertTrue(!isReaderFontPath("Literata/Literata-Variable.ttf"))
        assertTrue(!isReaderFontPath("../secret.woff2"))
        assertTrue(!isReaderFontPath("Literata/OFL.txt"))
    }

    @Test
    fun `every font offered is one the reader will serve`() {
        referenced().forEach { assertTrue("$it would be refused", isReaderFontPath(it)) }
    }
}
