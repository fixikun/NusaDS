package me.magnum.melonds.common.patching

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import me.magnum.melonds.domain.model.rom.Rom
import java.io.File

/**
 * Soft-patching: if a patch file with the same name as the ROM sits in the ROM's folder (for example `Game.nds` and
 * `Game.xdelta`), the patch is applied to a copy of the ROM in the app cache and that copy is loaded instead. The
 * original ROM is never modified. The patched copy is reused on later launches until the ROM or the patch changes.
 */
class RomPatcher(private val context: Context) {

    companion object {
        private const val TAG = "RomPatcher"
        private const val PATCHED_ROMS_DIR = "patched_roms"
    }

    data class PatchResult(val romUri: Uri, val patchName: String)

    /**
     * Returns the patch that would be applied to [rom], or null if there is none.
     */
    fun findPatch(rom: Rom): DocumentFile? {
        val parentUri = rom.parentTreeUri?.takeUnless { it == Uri.EMPTY } ?: return null
        val directory = when (parentUri.scheme) {
            "file" -> parentUri.path?.let { DocumentFile.fromFile(File(it)) }
            else -> DocumentFile.fromTreeUri(context, parentUri)
        } ?: return null

        val romBaseName = rom.fileName.substringBeforeLast('.').ifEmpty { return null }
        val candidates = PatchFormat.allExtensions.map { "$romBaseName.$it".lowercase() }.toSet()
        return try {
            directory.listFiles().firstOrNull { file ->
                file.isFile && file.name?.lowercase()?.let { it in candidates } == true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not look for a patch next to ${rom.fileName}", e)
            null
        }
    }

    /**
     * Applies the patch found next to [rom], if any, to the ROM file at [romUri] (which may already be an extracted
     * copy of a compressed ROM). Returns null when the ROM has no patch.
     *
     * @throws PatchException if the patch is invalid, unsupported or was made for another ROM
     */
    fun patchRomIfNeeded(rom: Rom, romUri: Uri): PatchResult? {
        val patch = findPatch(rom) ?: return null
        val patchName = patch.name ?: "patch"
        val format = PatchFormat.fromExtension(patchName.substringAfterLast('.')) ?: return null

        val cacheDir = File(context.externalCacheDir ?: context.cacheDir, PATCHED_ROMS_DIR)
        if (!cacheDir.isDirectory && !cacheDir.mkdirs()) {
            throw PatchException.Unsupported("Could not create the patched ROM cache")
        }

        val cacheKey = listOf(romUri.toString(), patch.uri.toString(), patch.length(), patch.lastModified(), fileStamp(romUri))
            .joinToString("|")
            .hashCode()
            .toUInt()
            .toString(16)
        val patchedFile = File(cacheDir, "$cacheKey.nds")
        if (patchedFile.isFile && patchedFile.length() > 0) {
            return PatchResult(Uri.fromFile(patchedFile), patchName)
        }

        // Only keep one patched ROM around: they are as big as the ROM itself.
        cacheDir.listFiles()?.forEach { it.delete() }

        val sourceFile = File(cacheDir, "source.tmp")
        val outputFile = File(cacheDir, "output.tmp")
        try {
            copyUriToFile(romUri, sourceFile)
            val patchBytes = context.contentResolver.openInputStream(patch.uri)?.use { it.readBytes() }
                ?: throw PatchException.Unsupported("Could not read $patchName")

            PatchApplier.apply(format, patchBytes, sourceFile, outputFile)
            if (!outputFile.renameTo(patchedFile)) {
                throw PatchException.Unsupported("Could not save the patched ROM")
            }
            Log.i(TAG, "Applied $patchName to ${rom.fileName}")
            return PatchResult(Uri.fromFile(patchedFile), patchName)
        } catch (e: Throwable) {
            outputFile.delete()
            patchedFile.delete()
            throw e
        } finally {
            sourceFile.delete()
        }
    }

    private fun fileStamp(uri: Uri): String {
        return when (uri.scheme) {
            "file" -> uri.path?.let { File(it) }?.let { "${it.length()}:${it.lastModified()}" } ?: ""
            else -> DocumentFile.fromSingleUri(context, uri)?.let { "${it.length()}:${it.lastModified()}" } ?: ""
        }
    }

    private fun copyUriToFile(uri: Uri, destination: File) {
        val input = when (uri.scheme) {
            "file" -> uri.path?.let { File(it).inputStream() }
            else -> context.contentResolver.openInputStream(uri)
        } ?: throw PatchException.Unsupported("Could not open the ROM file")

        input.use { stream ->
            destination.outputStream().use { stream.copyTo(it, 1 shl 20) }
        }
    }
}
