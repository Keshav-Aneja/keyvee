package com.keyvee.pianocoach.lab

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.Json

/** JSON settings used by the lab log and stable enough for tests/tools to share. */
val LabJson: Json = Json {
    prettyPrint = true
    encodeDefaults = true
    explicitNulls = false
}

/**
 * Writes a ZIP containing `session.json` and normalized `audio/NNNN.wav` entries
 * under `<cacheDir>/exports/`.
 *
 * [clear] deletes only `<cacheDir>/lab/` and `<cacheDir>/exports/`; canonical
 * path checks are enforced by [LabStorage].
 */
class LabExporterImpl(
    private val cacheRoot: File,
    private val json: Json = LabJson
) : LabExporter {
    constructor(
        context: Context,
        json: Json = LabJson
    ) : this(context.applicationContext.cacheDir, json)

    val exportsDirectory: File
        get() = LabStorage.exportsRoot(cacheRoot)

    override fun export(log: LabLog, audioFiles: List<File>): File {
        val safeSessionId = LabStorage.safeSessionId(log.sessionId)
        val exports = exportsDirectory
        if (!exports.mkdirs() && !exports.isDirectory) {
            throw IOException("Unable to create lab exports directory: ${exports.path}")
        }
        val canonicalExports = exports.canonicalFile
        require(canonicalExports.parentFile == cacheRoot.canonicalFile) {
            "Lab exports directory escaped the app cache: ${canonicalExports.path}"
        }

        val destination = File(canonicalExports, "lab-export-$safeSessionId.zip")
        val temporary = File(canonicalExports, "lab-export-$safeSessionId.zip.tmp")
        if (temporary.exists() && !temporary.delete()) {
            throw IOException("Unable to replace temporary lab export: ${temporary.path}")
        }

        try {
            val audioNames = audioFiles.mapIndexed { index, file ->
                if (!file.isFile) {
                    throw IOException("Lab audio clip is missing: ${file.path}")
                }
                "audio/${String.format(Locale.ROOT, "%04d.wav", index + 1)}"
            }
            val exportLog = log.copy(audio = audioNames)

            ZipOutputStream(BufferedOutputStream(FileOutputStream(temporary))).use { zip ->
                zip.putNextEntry(ZipEntry(LabStorage.SESSION_FILE))
                zip.write(json.encodeToString(LabLog.serializer(), exportLog).toByteArray(Charsets.UTF_8))
                zip.closeEntry()

                audioFiles.forEachIndexed { index, file ->
                    zip.putNextEntry(ZipEntry(audioNames[index]))
                    BufferedInputStream(FileInputStream(file)).use { input ->
                        input.copyTo(zip)
                    }
                    zip.closeEntry()
                }
            }

            if (destination.exists() && !destination.delete()) {
                throw IOException("Unable to replace lab export: ${destination.path}")
            }
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                if (!temporary.delete()) {
                    throw IOException("Unable to remove temporary lab export: ${temporary.path}")
                }
            }
            return destination
        } catch (error: Throwable) {
            temporary.delete()
            throw error
        }
    }

    override fun clear() {
        LabStorage.clear(cacheRoot)
    }
}
