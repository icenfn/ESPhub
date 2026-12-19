package io.esphub.app.core.project

/** File-name dispatch kept separate from the editor widget and grammar loading. */
object EditorSyntax {
    fun scopeFor(fileName: String): String? {
        val name = fileName.lowercase()
        return when {
            name == "cmakelists.txt" -> "source.cmake"
            name == "dockerfile" || name.startsWith("dockerfile.") -> "source.dockerfile"
            name in setOf("cargo.lock", "poetry.lock", "uv.lock") -> "source.toml"
            name in setOf(".bashrc", ".bash_profile", ".profile", ".zshrc") -> "source.shell"
            name == ".env" || name.startsWith(".env.") || name in setOf(".gitconfig", ".editorconfig") -> "source.ini"
            else -> when (name.substringAfterLast('.', "")) {
                "c", "h", "cpp", "cc", "cxx", "hpp", "hh", "hxx", "ino" -> "source.cpp"
                "py", "pyw", "pyi" -> "source.python"
                "js", "mjs", "cjs", "jsx", "ts", "mts", "cts", "tsx" -> "source.js"
                "java" -> "source.java"
                "kt", "kts" -> "source.kotlin"
                "rs" -> "source.rust"
                "go" -> "source.go"
                "json", "jsonc", "jsonl", "ipynb", "code-workspace" -> "source.json"
                "cmake" -> "source.cmake"
                "sh", "bash", "zsh", "fish" -> "source.shell"
                "yml", "yaml" -> "source.yaml"
                "toml" -> "source.toml"
                "ini", "cfg", "conf", "properties", "env" -> "source.ini"
                "md", "markdown", "mdown" -> "text.html.markdown"
                "html", "htm", "vue", "svelte" -> "text.html.basic"
                "css", "scss", "less" -> "source.css"
                "xml", "svg", "xsd", "xsl", "plist" -> "text.xml"
                "sql" -> "source.sql"
                "dockerfile" -> "source.dockerfile"
                else -> null
            }
        }
    }
}
