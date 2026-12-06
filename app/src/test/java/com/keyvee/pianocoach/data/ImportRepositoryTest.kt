package com.keyvee.pianocoach.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.keyvee.chart.SmfMidiParser
import com.keyvee.chart.MonophonicMelodyExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportRepositoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var database: AppDatabase
    private lateinit var fileStore: MidiFileStore
    private lateinit var songRepository: SongRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var importRepository: ImportRepository
    private lateinit var root: File

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        root = temporaryFolder.newFolder("import")
        fileStore = MidiFileStore(
            context = context,
            songsDirectory = File(root, "songs"),
            stagingDirectory = File(root, "staging")
        )

        settingsRepository = SettingsRepository(InMemoryPreferencesDataStore())
        songRepository = SongRepository(database, fileStore, settingsRepository)
        importRepository = ImportRepository(
            fileStore = fileStore,
            songDao = database.songDao(),
            settingsRepository = settingsRepository,
            parser = SmfMidiParser(),
            extractor = MonophonicMelodyExtractor(),
            newSongId = { "imported-song" },
            currentTimeMs = { 1_234_567L }
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun handBuiltMidiImportsPreviewsSavesAndDeletes() = runTest {
        val midiBytes = buildSimpleMidi()
        val source = File(root, "demo.mid")
        source.writeBytes(midiBytes)

        val prepared = importRepository.prepare(Uri.fromFile(source))
        assertEquals("demo.mid", prepared.displayName)
        assertEquals("demo", prepared.title)
        assertEquals(1, prepared.selectableTracks.size)
        assertEquals(0, prepared.defaultTrackIndex)

        val track = prepared.selectableTracks.single()
        val chart = importRepository.buildChart(prepared, track.index)
        assertEquals(2, chart.notes.size)
        assertEquals(listOf(60, 62), chart.notes.map { it.midi })
        assertEquals("Melody", chart.trackName)

        val saved = importRepository.save(prepared, chart, track)
        assertEquals("imported-song", saved.songId)
        assertArrayEquals(midiBytes, saved.midiFile.readBytes())
        assertFalse(prepared.stagedFile.file.exists())
        assertEquals(
            fileStore.songFile("imported-song").canonicalFile,
            saved.midiFile.canonicalFile
        )

        val row = database.songDao().getById("imported-song")
        requireNotNull(row)
        assertEquals("demo", row.title)
        assertEquals("demo.mid", row.fileName)
        assertEquals("Melody", row.trackName)
        assertEquals(1_234_567L, row.importedAt)
        assertEquals(2, row.noteCount)
        assertEquals(60, row.minMidi)
        assertEquals(62, row.maxMidi)
        assertEquals(chart, ChartJsonCodec.decode(row.chartJson))
        assertEquals("imported-song", settingsRepository.settings.first().lastSongId)

        val session = PracticeSessionEntity(
            id = "session",
            songId = "imported-song",
            startedAt = 1,
            completedAt = null,
            totalNotes = 2,
            firstTryCorrect = 0,
            wrongAttempts = 0
        )
        songRepository.saveSession(session)

        assertTrue(songRepository.deleteSong("imported-song"))
        assertNull(database.songDao().getById("imported-song"))
        assertEquals(
            emptyList<PracticeSessionEntity>(),
            database.practiceSessionDao().observeForSong("imported-song").first()
        )
        assertFalse(fileStore.songFile("imported-song").exists())
        assertNull(settingsRepository.settings.first().lastSongId)
    }

    @Test
    fun nonMidiExtensionIsRejectedBeforeStaging() = runTest {
        val source = File(root, "notes.wav")
        source.writeBytes(buildSimpleMidi())

        val error = runCatching {
            importRepository.prepare(Uri.fromFile(source))
        }.exceptionOrNull()

        assertTrue(error is MidiImportError.NotMidiFile)
        assertEquals(MidiImportError.NOT_MIDI_MESSAGE, error?.message)
    }

    private fun buildSimpleMidi(): ByteArray {
        val track = ByteArrayOutputStream()

        val trackName = "Melody".toByteArray(StandardCharsets.US_ASCII)
        track.write(0x00) // delta
        track.write(0xFF)
        track.write(0x03)
        track.write(trackName.size)
        track.write(trackName)

        track.write(0x00) // delta
        track.write(0xFF)
        track.write(0x51)
        track.write(0x03)
        track.write(0x07) // 500,000 microseconds per quarter note
        track.write(0xA1)
        track.write(0x20)

        track.write(0x00) // delta
        track.write(0x90) // note-on channel 1
        track.write(60) // C4
        track.write(100)

        track.write(0x83) // delta 480 -> half a second at 120 BPM
        track.write(0x60)
        track.write(0x80) // note-off channel 1
        track.write(60)
        track.write(0x40)

        track.write(0x00) // delta
        track.write(0x90)
        track.write(62) // D4
        track.write(100)

        track.write(0x83) // delta 480
        track.write(0x60)
        track.write(0x80)
        track.write(62)
        track.write(0x40)

        track.write(0x00) // end of track
        track.write(0xFF)
        track.write(0x2F)
        track.write(0x00)

        val output = ByteArrayOutputStream()
        output.write("MThd".toByteArray(StandardCharsets.US_ASCII))
        writeInt(output, 6)
        writeShort(output, 0) // format 0
        writeShort(output, 1) // one track
        writeShort(output, 480) // PPQ
        output.write("MTrk".toByteArray(StandardCharsets.US_ASCII))
        writeInt(output, track.size())
        output.write(track.toByteArray())
        return output.toByteArray()
    }

    private fun writeShort(output: ByteArrayOutputStream, value: Int) {
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }

    private fun writeInt(output: ByteArrayOutputStream, value: Int) {
        output.write((value ushr 24) and 0xFF)
        output.write((value ushr 16) and 0xFF)
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }
}
