package com.keyvee.pianocoach.lab

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Creates the FileProvider-backed `ACTION_SEND` intent for a lab ZIP.
 *
 * The provider entry lives in the app manifest and uses the authority
 * `<packageName>.fileprovider`. The UI is responsible for starting the chooser.
 */
object LabExportShare {
    fun createSendIntent(context: Context, zipFile: File): Intent {
        require(zipFile.isFile) { "Lab export does not exist: ${zipFile.path}" }
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, zipFile)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("Lab export", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun createChooser(context: Context, zipFile: File): Intent =
        Intent.createChooser(createSendIntent(context, zipFile), "Share lab export")
}
