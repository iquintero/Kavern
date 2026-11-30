package com.iquintero.kavern.ui.seriesdetail

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SeriesDownloadTreeTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the tree lists folders first, by name, and sizes a folder by what is in it`() {
        val root = folder.newFolder("series")
        java.io.File(root, "b.txt").writeText("12345")
        java.io.File(root, "A.txt").writeText("123")
        java.io.File(root, "zdir").mkdir()
        java.io.File(root, "zdir/x.bin").writeText("1234567")

        val tree = buildFileTree(root)

        assertEquals(listOf("zdir", "A.txt", "b.txt"), tree.children.map { it.name })
        assertEquals(15L, tree.size)
        assertEquals(7L, tree.children.first().size)
    }

    @Test
    fun `only folders that are open show what is in them`() {
        val root = folder.newFolder("series")
        java.io.File(root, "zdir").mkdir()
        java.io.File(root, "zdir/x.bin").writeText("1")
        val tree = buildFileTree(root)
        val dir = tree.children.first()

        assertEquals(listOf("series" to 0, "zdir" to 1), flattenTree(listOf(tree), mapOf(tree.path to true)).map { it.first.name to it.second })
        assertEquals(listOf("series" to 0, "zdir" to 1, "x.bin" to 2), flattenTree(listOf(tree), mapOf(tree.path to true, dir.path to true)).map { it.first.name to it.second })
        assertEquals(listOf("series" to 0), flattenTree(listOf(tree), emptyMap()).map { it.first.name to it.second })
    }
}
