package com.signa

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Enforces AGENTS.md §4: every dependency and the Gradle distribution are pinned.
 * Gradle runs unit tests with the module directory (android/app) as working directory.
 */
class PinnedVersionsTest {

    private val androidDir = File("..").canonicalFile

    @Test
    fun versionCatalogHasOnlyExactVersions() {
        val catalog = File(androidDir, "gradle/libs.versions.toml").readLines()
        val versionsSection = catalog
            .dropWhile { it.trim() != "[versions]" }.drop(1)
            .takeWhile { !it.trim().startsWith("[") }
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }

        assertTrue("no versions found in catalog", versionsSection.isNotEmpty())
        val exact = Regex("""^[A-Za-z0-9]+ = "\d+(\.\d+)+"$""")
        versionsSection.forEach { line ->
            assertTrue("unpinned or non-exact version: $line", exact.matches(line))
        }
    }

    @Test
    fun catalogDoesNotDeclareInlineVersions() {
        val catalog = File(androidDir, "gradle/libs.versions.toml").readText()
        val inline = Regex("""version\s*=\s*"""").findAll(catalog).toList()
        assertTrue("use version.ref, not inline versions", inline.isEmpty())
    }

    @Test
    fun buildScriptsHaveNoDynamicVersions() {
        val scripts = androidDir.walkTopDown()
            .onEnter { it.name != "build" && !it.name.startsWith(".") }
            .filter { it.name.endsWith(".gradle.kts") }
            .toList()
        assertTrue("no build scripts found", scripts.isNotEmpty())
        val dynamic = Regex("""["']([\w.\-]+:){2}[^"']*(\+|latest)[^"']*["']""")
        scripts.forEach { f ->
            assertTrue("dynamic version in ${f.name}", dynamic.find(f.readText()) == null)
        }
    }

    @Test
    fun gradleWrapperIsChecksumPinned() {
        val props = File(androidDir, "gradle/wrapper/gradle-wrapper.properties").readText()
        assertTrue("wrapper must set distributionSha256Sum", Regex("""distributionSha256Sum=[0-9a-f]{64}""").containsMatchIn(props))
    }
}
