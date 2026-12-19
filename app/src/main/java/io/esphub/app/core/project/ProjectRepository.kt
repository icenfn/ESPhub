package io.esphub.app.core.project

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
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
            val archiveName = uri.lastPathSegment?.substringBeforeLast('.') ?: "project"
            val suggestedName = sanitizeName(archiveName.ifBlank { "project" })
            val target = uniqueTarget(suggestedName)
            runCatching {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }.getOrElse {
                Files.move(staging.toPath(), target.toPath())
            }
            ProjectInfo(target)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun importDirectory(resolver: ContentResolver, treeUri: Uri): ProjectInfo = withContext(Dispatchers.IO) {
        val staging = File(root(), ".import-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            val displayName = resolver.query(
                DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }.orEmpty()
            copyDocumentTree(resolver, treeUri, treeId, staging)
            val target = uniqueTarget(sanitizeName(displayName.ifBlank { "project" }))
            runCatching {
                Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }.getOrElse {
                Files.move(staging.toPath(), target.toPath())
            }
            ProjectInfo(target)
        } finally {
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    suspend fun delete(project: ProjectInfo) = withContext(Dispatchers.IO) {
        ensureProject(project.directory).deleteRecursively()
    }

    fun nextGitDirectoryName(url: String): String {
        val source = url.trim().trimEnd('/').substringBefore('?').substringAfterLast('/').substringAfterLast(':')
        val base = source.substringBeforeLast(".git").ifBlank { "project" }
        return uniqueTarget(sanitizeName(base)).name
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

    private fun copyDocumentTree(resolver: ContentResolver, treeUri: Uri, parentId: String, targetDirectory: File) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        resolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (cursor.moveToNext()) {
                val documentId = cursor.getString(idIndex)
                val name = cursor.getString(nameIndex).orEmpty()
                require(name.isNotBlank() && name != "." && name != ".." && File(name).name == name) {
                    "外部目录包含非法文件名"
                }
                val target = File(targetDirectory, name).canonicalFile
                require(target.toPath().startsWith(targetDirectory.canonicalFile.toPath())) {
                    "外部目录包含越界路径"
                }
                if (cursor.getString(mimeIndex) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    target.mkdirs()
                    copyDocumentTree(resolver, treeUri, documentId, target)
                } else {
                    target.parentFile?.mkdirs()
                    resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId))
                        ?.use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                        ?: throw FileNotFoundException("无法读取外部文件：$name")
                }
            }
        } ?: throw FileNotFoundException("无法读取外部目录")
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

}

private fun projectDirectorySize(directory: File): Long = directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }
private fun projectFileCount(directory: File): Int = directory.walkTopDown().count { it.isFile }
