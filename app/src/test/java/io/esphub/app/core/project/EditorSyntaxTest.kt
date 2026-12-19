package io.esphub.app.core.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EditorSyntaxTest {
    private val examples = mapOf(
        "main.py" to "source.python", "typing.pyi" to "source.python",
        "platformio.ini" to "source.ini", ".env.local" to "source.ini",
        "Cargo.toml" to "source.toml", "Cargo.lock" to "source.toml",
        "settings.JSON" to "source.json", "settings.jsonc" to "source.json",
        "sketch.ino" to "source.cpp", "driver.hpp" to "source.cpp",
        "CMakeLists.txt" to "source.cmake", "toolchain.cmake" to "source.cmake",
        ".bashrc" to "source.shell", "install.sh" to "source.shell",
        "ci.yaml" to "source.yaml", "README.md" to "text.html.markdown",
        "main.ts" to "source.js", "App.tsx" to "source.js", "main.mjs" to "source.js",
        "Main.java" to "source.java", "build.gradle.kts" to "source.kotlin",
        "main.rs" to "source.rust", "main.go" to "source.go",
        "index.html" to "text.html.basic", "style.css" to "source.css",
        "AndroidManifest.xml" to "text.xml", "logo.svg" to "text.xml",
        "schema.sql" to "source.sql", "Dockerfile.dev" to "source.dockerfile",
    )

    @Test fun mapsCommonProjectFiles() {
        examples.forEach { (name, expected) -> assertEquals(name, expected, EditorSyntax.scopeFor(name)) }
    }

    @Test fun leavesUnknownAndBinaryFilesUnhighlighted() {
        listOf("firmware.bin", "module.mpy", "photo.png", "README", "yarn.lock", "notes.txt").forEach {
            assertNull(it, EditorSyntax.scopeFor(it))
        }
    }

    @Test fun everyMappedScopeHasABundledGrammar() {
        val assets = File("src/main/assets")
        val registry = File(assets, "textmate/languages.json").readText()
        val scopes = Regex("\"scopeName\"\\s*:\\s*\"([^\"]+)\"")
            .findAll(registry).map { it.groupValues[1] }.toSet()
        examples.values.forEach { assertTrue("Unregistered scope: $it", it in scopes) }
        Regex("\"grammar\"\\s*:\\s*\"([^\"]+)\"").findAll(registry).forEach {
            assertTrue("Missing grammar: ${it.groupValues[1]}", File(assets, it.groupValues[1]).isFile)
        }
    }
}
