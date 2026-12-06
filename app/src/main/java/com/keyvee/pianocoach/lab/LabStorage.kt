package com.keyvee.pianocoach.lab

import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Owns the on-device lab directory layout.
 *
 * Lab data is always under `<cacheDir>/lab/` and exports are always under
 * `<cacheDir>/exports/`. All destructive operations are constrained to those
 * two canonical directories.
 */
object LabStorage {
    const val LAB_DIRECTORY = "lab"
    const val EXPORTS_DIRECTORY = "exports"
    const val AUDIO_DIRECTORY = "audio"
    const val SESSION_FILE = "session.json"

    fun labRoot(cacheRoot: File): File = File(cacheRoot, LAB_DIRECTORY)

    fun exportsRoot(cacheRoot: File): File = File(cacheRoot, EXPORTS_DIRECTORY)

    fun sessionDir(cacheRoot: File, sessionId: String): File =
        File(labRoot(cacheRoot), safeSessionId(sessionId))

    fun audioDir(sessionDir: File): File = File(sessionDir, AUDIO_DIRECTORY)

    fun clipRelativePath(clipNumber: Int): String {
        require(clipNumber > 0) { "clipNumber must be positive" }
        return "$AUDIO_DIRECTORY/${String.format(Locale.ROOT, "%04d.wav", clipNumber)}"
    }

    fun safeSessionId(rawSessionId: String): String {
        require(rawSessionId.isNotBlank()) { "sessionId must not be blank" }
        val sanitized = rawSessionId
            .trim()
            .replace("..", "_")
            .map { character ->
                if (character.isLetterOrDigit() || character == '-' || character == '_' || character == '.') {
                    character
                } else {
                    '_'
                }
            }
            .joinToString(separator = "")
            .trim('.')
            .take(80)
        return if (sanitized.isBlank() || sanitized.all { it == '.' || it == '_' }) {
            "session"
        } else {
            sanitized
        }
    }

    /**
     * Deletes only the two lab-owned cache directories. The caller must already
     * be working from the app cache root; [cacheRoot] is canonicalized and each
     * target is checked to be a direct child before recursive deletion.
     */
    fun clear(cacheRoot: File) {
        val canonicalCache = cacheRoot.canonicalFile
        deleteOwnedDirectory(labRoot(canonicalCache), canonicalCache)
        deleteOwnedDirectory(exportsRoot(canonicalCache), canonicalCache)
    }

    fun deleteSessionDir(cacheRoot: File, sessionId: String) {
        val canonicalCache = cacheRoot.canonicalFile
        val lab = labRoot(canonicalCache).canonicalFile
        val target = sessionDir(canonicalCache, sessionId).canonicalFile
        require(target.parentFile == lab) {
            "Refusing to delete a directory outside the lab root: ${target.path}"
        }
        deleteDirectory(target)
    }

    private fun deleteOwnedDirectory(target: File, canonicalCache: File) {
        val canonicalTarget = target.canonicalFile
        require(canonicalTarget.parentFile == canonicalCache) {
            "Refusing to delete a directory outside the app cache: ${canonicalTarget.path}"
        }
        deleteDirectory(canonicalTarget)
    }

    private fun deleteDirectory(directory: File) {
        if (!directory.exists()) return
        if (!directory.isDirectory) {
            throw IOException("Lab cache path is not a directory: ${directory.path}")
        }
        if (!directory.deleteRecursively()) {
            throw IOException("Unable to delete lab cache directory: ${directory.path}")
        }
    }
}
