package com.keyvee.pianocoach.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioRecordFactory
import com.keyvee.pianocoach.audio.DefaultDetectorSessionFactory
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.audio.DetectorSessionSettings
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.lab.LabExporter
import com.keyvee.pianocoach.lab.LabExporterImpl
import com.keyvee.pianocoach.lab.LabRecorderConfig
import com.keyvee.pianocoach.lab.LabRecorderImpl
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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

    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val latestSettings = AtomicReference(AppSettings())

    /**
     * One factory for practice and lab so only one live microphone stream can
     * exist across the process.
     */
    val audioCaptureFactory: AudioCaptureFactory = AudioRecordFactory(applicationContext)

    val detectorSessionFactory: DetectorSessionFactory = DefaultDetectorSessionFactory(
        settingsProvider = {
            val settings = latestSettings.get()
            DetectorSessionSettings.of(
                inputGain = settings.inputGain,
                noteThresholdDb = settings.noteThresholdDb
            )
        }
    )

    val labExporter: LabExporter = LabExporterImpl(applicationContext)

    init {
        settingsScope.launch {
            settingsRepository.settings.collect { latestSettings.set(it) }
        }
    }

    fun createLabRecorder(config: LabRecorderConfig): LabRecorderImpl =
        LabRecorderImpl(applicationContext, config)
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }
