package io.esphub.app.storage

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal class WorkspaceStorage(private val directory: File) {
    private fun root(): File {
        // Canonicalize the parent: Android may alias /data/user/0 with /data/data.
        val parent = directory.parentFile!!.canonicalFile
        val root = File(parent, directory.name)
        Files.createDirectories(parent.toPath())
        if (!root.exists() && !root.mkdir() && !root.isDirectory) fail("Cannot create workspace")
        if (Files.isSymbolicLink(root.toPath()) || !root.isDirectory) fail("Invalid workspace")
        return root
    }

    fun resolve(id: String): File {
        val root = root()
        if (id == ROOT_ID) return root
        if (!id.startsWith("$ROOT_ID:")) fail("Unknown document")
        val parts = id.removePrefix("$ROOT_ID:").split('/')
        if (parts.isEmpty()) fail("Invalid document ID")
        var file = root
        parts.forEach { part ->
            validateName(part)
            file = File(file, part)
            if (Files.isSymbolicLink(file.toPath())) fail("Symbolic links are not shared")
        }
        if (!file.toPath().startsWith(root.toPath()) ||
            (!Files.isDirectory(file.toPath(), NOFOLLOW_LINKS) &&
                !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        ) fail("Document not found")
        return file
    }

    fun id(file: File): String {
        val relative = root().toPath().relativize(file.toPath()).toString()
        return if (relative.isEmpty()) ROOT_ID else "$ROOT_ID:$relative"
    }

    fun children(id: String): List<File> {
        val parent = resolve(id)
        if (!parent.isDirectory) fail("Not a directory")
        return (parent.listFiles() ?: fail("Cannot read directory")).filter {
            !Files.isSymbolicLink(it.toPath()) &&
                (Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) || Files.isDirectory(it.toPath(), NOFOLLOW_LINKS))
        }
    }

    fun create(parentId: String, name: String, isDirectory: Boolean): File {
        val parent = resolve(parentId)
        if (!parent.isDirectory) fail("Not a directory")
        validateName(name)
        val target = File(parent, name).toPath()
        return if (isDirectory) Files.createDirectory(target).toFile() else Files.createFile(target).toFile()
    }

    fun rename(id: String, name: String): File {
        if (id == ROOT_ID) fail("Cannot rename workspace root")
        val file = resolve(id)
        validateName(name)
        val target = File(file.parentFile, name)
        if (file == target) return file
        if (Files.exists(target.toPath(), NOFOLLOW_LINKS) || !file.renameTo(target)) fail("Cannot rename document")
        return target
    }

    fun delete(id: String) {
        if (id == ROOT_ID) fail("Cannot delete workspace root")
        Files.walkFileTree(resolve(id).toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private fun validateName(name: String) {
        if (name.isBlank() || name == "." || name == ".." || '/' in name || '\\' in name || '\u0000' in name) {
            fail("Invalid file name")
        }
    }

    private fun fail(message: String): Nothing = throw FileNotFoundException(message)

    companion object {
        const val ROOT_ID = "workspace"
    }
}
