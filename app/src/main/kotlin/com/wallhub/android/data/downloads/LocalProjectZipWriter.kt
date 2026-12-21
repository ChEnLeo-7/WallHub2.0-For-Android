package com.wallhub.android.data.downloads

import android.content.Context
import android.net.Uri
import com.wallhub.android.core.model.LocalProjectFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Produces ZIP archives consumable by the Wallpaper Engine web-wallpaper importers
 * (WallpaperEnginePlus module / coexistence edition). Directory-based projects are packed
 * from their individual files; standalone ZIP web wallpapers are copied through as-is.
 * Entries are stored at the archive root using project-relative paths; the archive file
 * name doubles as the imported wallpaper's display name.
 */
internal object LocalProjectZipWriter {
    private const val OUTPUT_DIRECTORY = "web-import"
    private const val RETENTION_MILLIS = 24L * 60L * 60L * 1000L
    private const val FALLBACK_NAME = "webwallpaper"

    fun writeProjectZip(
        context: Context,
        title: String,
        files: List<LocalProjectFile>,
    ): Result<File> =
        runCatching {
            val output = prepareOutput(context, title)
            ZipOutputStream(output.outputStream().buffered()).use { zip ->
                files.forEach { file ->
                    val entryName = file.relativePath
                    if (entryName.isBlank() || entryName.startsWith("/") || entryName.split('/').any { it == ".." }) {
                        return@forEach
                    }
                    val input =
                        runCatching { context.contentResolver.openInputStream(Uri.parse(file.contentUri)) }
                            .getOrNull()
                            ?: return@forEach
                    input.use { stream ->
                        zip.putNextEntry(ZipEntry(entryName))
                        stream.copyTo(zip)
                        zip.closeEntry()
                    }
                }
            }
            output
        }

    /**
     * Copies a standalone ZIP web wallpaper into the import directory so it can be shared
     * through a grantable content URI. The archive already holds a complete web project, so
     * it is passed through as-is instead of being re-packed from individual files.
     */
    fun copyStandaloneZip(
        context: Context,
        title: String,
        sourceUri: Uri,
    ): Result<File> =
        runCatching {
            val output = prepareOutput(context, title)
            val input =
                context.contentResolver.openInputStream(sourceUri)
                    ?: error("Cannot open source web wallpaper archive")
            input.use { stream ->
                output.outputStream().use { target -> stream.copyTo(target) }
            }
            output
        }

    private fun prepareOutput(
        context: Context,
        title: String,
    ): File {
        val directory = File(context.filesDir, OUTPUT_DIRECTORY)
        val deadline = System.currentTimeMillis() - RETENTION_MILLIS
        directory.listFiles()?.forEach { stale ->
            if (stale.isFile && stale.lastModified() < deadline) {
                stale.delete()
            }
        }
        check(directory.isDirectory || directory.mkdirs()) { "Failed to create web import directory" }
        val safeName =
            title
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                .trim()
                .ifBlank { FALLBACK_NAME }
        return File(directory, "$safeName.zip")
    }
}