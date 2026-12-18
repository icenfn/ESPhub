package io.esphub.app.core.project

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ProjectInfo(
    val directory: File,
    val name: String = directory.name,
    val type: String = detectProjectType(directory),
    val sizeBytes: Long = projectDirectorySize(directory),
    val fileCount: Int = projectFileCount(directory),
) {
    val lastModified: Long get() = directory.lastModified()
}

class ProjectRepository(private val workspace: File) {
    suspend fun list(): List<ProjectInfo> = withContext(Dispatchers.IO) {
        root().listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedBy { it.name.lowercase() }
            .map(::ProjectInfo)
    }

    suspend fun importZip(resolver: ContentResolver, uri: Uri): ProjectInfo = withContext(Dispatchers.IO) {
        val staging = File(root(), ".import-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            resolver.openInputStream(uri)?.use { extractZip(it, staging) }
                ?: throw FileNotFoundException("无法读取 ZIP 文件")
            val projectRoot = findProjectRoot(staging)
            val archiveName = uri.lastPathSegment?.substringBeforeLast('.') ?: "project"
            val suggestedName = sanitizeName((projectRoot.takeUnless { it == staging }?.name ?: archiveName).ifBlank { "project" })
            val target = uniqueTarget(suggestedName)
            runCatching {
                Files.move(projectRoot.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }.getOrElse {
                Files.move(projectRoot.toPath(), target.toPath())
            }
            ProjectInfo(target)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun delete(project: ProjectInfo) = withContext(Dispatchers.IO) {
        ensureProject(project.directory).deleteRecursively()
    }

    suspend fun exportZip(project: ProjectInfo, output: OutputStream) = withContext(Dispatchers.IO) {
        val root = ensureProject(project.directory)
        ZipOutputStream(output.buffered()).use { zip ->
            Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir != root.toPath()) {
                        val name = root.toPath().relativize(dir).toString().replace(File.separatorChar, '/') + "/"
                        zip.putNextEntry(ZipEntry(name))
                        zip.closeEntry()
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!Files.isSymbolicLink(file)) {
                        val name = root.toPath().relativize(file).toString().replace(File.separatorChar, '/')
                        zip.putNextEntry(ZipEntry(name))
                        Files.newInputStream(file).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }

    private fun extractZip(input: InputStream, staging: File) {
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val relative = entry.name.replace('\\', '/')
                if (relative.startsWith('/') || relative.split('/').any { it == ".." }) {
                    throw SecurityException("ZIP 包含越界路径")
                }
                val target = File(staging, relative).canonicalFile
                if (!target.toPath().startsWith(staging.canonicalFile.toPath())) {
                    throw SecurityException("ZIP 包含非法路径")
                }
                if (entry.isDirectory) target.mkdirs()
                else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
                zip.closeEntry()
            }
        }
    }

    private fun findProjectRoot(staging: File): File {
        val candidates = mutableListOf<File>()
        Files.walk(staging.toPath(), 5).use { paths ->
            paths.filter { Files.isDirectory(it) }.forEach { candidates += it.toFile() }
        }
        return candidates
            .map { it to projectScore(it) }
            .filter { it.second > 0 }
            .maxWithOrNull(compareBy<Pair<File, Int>> { it.second }.thenByDescending { depth(it.first) })
            ?.first
            ?: deepestSingleDirectory(staging)
    }

    private fun projectScore(dir: File): Int {
        val names = dir.list()?.toSet().orEmpty()
        return listOf("CMakeLists.txt", "idf_component.yml", "sdkconfig", "sdkconfig.defaults", "Kconfig", "partitions.csv")
            .count(names::contains) + (if ("main" in names) 3 else 0) + (if ("components" in names) 2 else 0)
    }

    private fun deepestSingleDirectory(start: File): File {
        var current = start
        while (true) {
            val children = current.listFiles().orEmpty().filterNot { it.name.startsWith(".") }
            if (children.size != 1 || !children.single().isDirectory) return current
            current = children.single()
        }
    }

    private fun root(): File = workspace.apply { mkdirs() }

    private fun ensureProject(directory: File): File {
        val target = directory.canonicalFile
        if (!target.toPath().startsWith(root().canonicalFile.toPath()) || !target.isDirectory) {
            throw FileNotFoundException("项目目录无效")
        }
        return target
    }

    private fun uniqueTarget(name: String): File {
        var target = File(root(), name)
        var index = 2
        while (target.exists()) target = File(root(), "${name}-${index++}")
        return target
    }

    private fun sanitizeName(name: String): String = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.').ifBlank { "project" }

    companion object {
        private fun depth(file: File): Int = file.toPath().nameCount

    }
}

private fun detectProjectType(directory: File): String = when {
    File(directory, "idf_component.yml").exists() || File(directory, "sdkconfig").exists() -> "ESP-IDF"
    File(directory, "CMakeLists.txt").exists() -> "CMake"
    File(directory, "Cargo.toml").exists() -> "Rust"
    File(directory, "package.json").exists() -> "Node.js"
    else -> "Linux 项目"
}

private fun projectDirectorySize(directory: File): Long = directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
private fun projectFileCount(directory: File): Int = directory.walkTopDown().count { it.isFile }
