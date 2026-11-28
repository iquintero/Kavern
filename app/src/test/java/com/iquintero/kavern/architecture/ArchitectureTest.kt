package com.iquintero.kavern.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The layers of the app and which way they may depend on each other, checked from the imports of the source files:
 *
 * - `domain` is the app's own model of things and knows nothing of Android, the network, the database or the screens.
 * - `data` reads and writes them (network, database, repositories) and knows nothing of the screens.
 * - `core` is what everything shares (settings, logging, the network clients, the container) and knows nothing of the screens.
 * - `ui` shows them and does not reach into the network or the database types: it asks a repository.
 *
 * Code that broke a rule before the rule was written is listed in `architecture/baseline.txt`. A file may not get worse, and a
 * file that got better has to be taken off the list (or lowered), so the list can only shrink.
 * To rewrite it after a change: `UPDATE_ARCHITECTURE_BASELINE=1 ./gradlew testDebugUnitTest --tests '*ArchitectureTest'`.
 */
class ArchitectureTest {
    private val root = "com.iquintero.kavern"
    private val sourceDir = File("src/main/java/com/iquintero/kavern")
    private val baselineFile = File("src/test/resources/architecture/baseline.txt")

    private data class Rule(
        val name: String,
        /** The files the rule is about, by their path under the source folder. */
        val applies: (String) -> Boolean,
        /** What they may not import. */
        val forbidden: (String) -> Boolean,
    )

    private fun inLayer(
        path: String,
        vararg layers: String,
    ) = layers.any { path == it || path.startsWith("$it/") }

    private fun imports(prefix: String): (String) -> Boolean = { import -> import.startsWith("$root.$prefix.") || import == "$root.$prefix" }

    private val rules =
        listOf(
            Rule(
                "domain-is-pure",
                applies = { inLayer(it, "domain") },
                forbidden = { it.startsWith("android.") || it.startsWith("androidx.") || listOf("core", "data", "ui", "grimmory").any { p -> imports(p)(it) } },
            ),
            Rule(
                "data-does-not-know-ui",
                applies = { inLayer(it, "data", "grimmory") },
                forbidden = imports("ui"),
            ),
            Rule(
                "core-does-not-know-ui",
                applies = { inLayer(it, "core") },
                forbidden = imports("ui"),
            ),
            Rule(
                "core-infrastructure-does-not-know-data",
                // The container wires everything and the jobs start from it, so they may know the data layer.
                applies = { inLayer(it, "core") && !inLayer(it, "core/di", "core/sync") },
                forbidden = imports("data") or imports("grimmory"),
            ),
            Rule(
                "ui-does-not-reach-into-network-or-database-types",
                applies = { inLayer(it, "ui") },
                forbidden = imports("data.api") or imports("data.local") or imports("data.mapper"),
            ),
        )

    private infix fun ((String) -> Boolean).or(other: (String) -> Boolean): (String) -> Boolean = { this(it) || other(it) }

    /** "rule|file" to how many imports break it. */
    private fun violations(): Map<String, Int> {
        val found = sortedMapOf<String, Int>()
        sourceDir
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val path = file.relativeTo(sourceDir).invariantSeparatorsPath
                val imported = file.readLines().filter { it.startsWith("import ") }.map { it.removePrefix("import ").substringBefore(" as ").trim() }
                for (rule in rules) {
                    if (!rule.applies(path)) continue
                    val count = imported.count(rule.forbidden)
                    if (count > 0) found["${rule.name}|$path"] = count
                }
            }
        return found
    }

    private fun baseline(): Map<String, Int> =
        if (!baselineFile.exists()) {
            emptyMap()
        } else {
            baselineFile
                .readLines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .associate { line -> line.substringBeforeLast("=") to line.substringAfterLast("=").toInt() }
        }

    private fun render(map: Map<String, Int>) =
        "# Imports that break the layering rules in ArchitectureTest, by rule and file. This list may only shrink.\n" +
            map.entries.joinToString("\n") { "${it.key}=${it.value}" } + "\n"

    @Test
    fun `the layers depend on each other only in the allowed direction`() {
        val actual = violations()
        if (System.getenv("UPDATE_ARCHITECTURE_BASELINE") == "1") {
            baselineFile.parentFile.mkdirs()
            baselineFile.writeText(render(actual))
            return
        }
        val allowed = baseline()
        val worse = actual.filter { (key, count) -> count > (allowed[key] ?: 0) }
        assertTrue(
            "New imports break the layering (rule|file=count; was):\n" + worse.entries.joinToString("\n") { "${it.key}=${it.value} (was ${allowed[it.key] ?: 0})" },
            worse.isEmpty(),
        )
        val better = allowed.filter { (key, count) -> (actual[key] ?: 0) < count }
        assertTrue(
            "These got better, so lower them in architecture/baseline.txt (UPDATE_ARCHITECTURE_BASELINE=1):\n" +
                better.entries.joinToString("\n") { "${it.key}=${it.value} (now ${actual[it.key] ?: 0})" },
            better.isEmpty(),
        )
    }

    @Test
    fun `every rule has something to look at`() {
        val files =
            sourceDir
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .map { it.relativeTo(sourceDir).invariantSeparatorsPath }
                .toList()
        assertTrue("the source folder was not found from ${File(".").absolutePath}", files.size > 100)
        rules.forEach { rule -> assertTrue("${rule.name} applies to no file", files.any(rule.applies)) }
    }
}
