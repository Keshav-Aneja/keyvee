package com.keyvee.pianocoach.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.keyvee.pianocoach.data.AppDataLayer

/**
 * Manual dependency container for the single-activity app.
 *
 * The data layer owns Room, DataStore, the MIDI parser/extractor and the
 * repositories. Screens receive this container through [LocalAppContainer].
 */
class AppContainer(context: Context) {
    val applicationContext: Context = context.applicationContext
    val dataLayer: AppDataLayer = AppDataLayer.getInstance(applicationContext)

    val songRepository get() = dataLayer.songRepository
    val importRepository get() = dataLayer.importRepository
    val settingsRepository get() = dataLayer.settingsRepository
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }
