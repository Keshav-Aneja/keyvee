package com.keyvee.pianocoach.ui.navigation

import android.net.Uri

object Routes {
    const val LIBRARY = "library"
    const val IMPORT = "import"
    const val SETTINGS = "settings"
    const val LAB = "lab"

    const val PRACTICE_ARG_SONG_ID = "songId"
    const val PRACTICE = "practice/{$PRACTICE_ARG_SONG_ID}"

    fun practice(songId: String): String = "practice/${Uri.encode(songId)}"
}
