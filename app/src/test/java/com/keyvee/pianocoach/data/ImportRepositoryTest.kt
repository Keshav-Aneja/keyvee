package com.keyvee.pianocoach.data

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.keyvee.chart.ChartMode
import com.keyvee.chart.ChartNote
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

    @Test
    fun polyphonicImportMergesTracksAndSavesChordMetadata() = runTest {
        val source = File(root, "two-hands.mid")
        source.writeBytes(buildPolyphonicMidi())

        val prepared = importRepository.prepare(Uri.fromFile(source))
        assertEquals(listOf(0, 1, 3), prepared.selectableTracks.map { it.index })
        assertEquals(listOf(0, 1), prepared.defaultPolyphonicTrackIndices)

        val chart = importRepository.buildChart(
            prepared = prepared,
            trackIndices = listOf(1, 0),
            mode = ChartMode.POLYPHONIC
        )

        assertEquals(2, chart.version)
        assertEquals(ChartMode.POLYPHONIC, chart.mode)
        assertEquals(listOf(0, 1), chart.trackIndices)
        assertEquals(0, chart.trackIndex)
        assertNull(chart.trackName)
        assertEquals(
            listOf(listOf(48, 60, 64, 67), listOf(50, 62, 65, 69)),
            chart.notes.map { it.expectedMidis }
        )
        assertEquals(listOf(67, 69), chart.notes.map { it.midi })
        assertEquals(listOf(0L, 500L), chart.notes.map { it.startMs })

        val saved = importRepository.save(
            prepared = prepared,
            chart = chart,
            track = prepared.selectableTracks.first()
        )
        val row = requireNotNull(database.songDao().getById(saved.songId))
        assertEquals(8, row.noteCount)
        assertEquals(48, row.minMidi)
        assertEquals(69, row.maxMidi)
        assertNull(row.trackName)
        assertEquals(chart, ChartJsonCodec.decode(row.chartJson))
    }

    @Test
    fun monophonicBuildMatchesTheExistingTopNoteChart() = runTest {
        val source = File(root, "two-hands.mid")
        source.writeBytes(buildPolyphonicMidi())
        val prepared = importRepository.prepare(Uri.fromFile(source))

        val legacy = importRepository.buildChart(prepared, trackIndex = 0)
        val generic = importRepository.buildChart(
            prepared = prepared,
            trackIndices = listOf(0),
            mode = ChartMode.MONOPHONIC
        )

        assertEquals(legacy, generic)
        assertEquals(1, legacy.version)
        assertEquals(ChartMode.MONOPHONIC, legacy.mode)
        assertEquals(listOf(0), legacy.trackIndices)
        assertEquals("Piano RH", legacy.trackName)
        assertEquals(
            listOf(
                ChartNote(
                    index = 0,
                    midi = 67,
                    expectedMidis = listOf(67),
                    startMs = 0,
                    durationMs = 500,
                    velocity = 100
                ),
                ChartNote(
                    index = 1,
                    midi = 69,
                    expectedMidis = listOf(69),
                    startMs = 500,
                    durationMs = 500,
                    velocity = 100
                )
            ),
            legacy.notes
        )
    }

    @Test
    fun polyphonicBuildRejectsEmptyUnknownPercussionAndUnplayableTracks() = runTest {
        val source = File(root, "two-hands.mid")
        source.writeBytes(buildPolyphonicMidi())
        val prepared = importRepository.prepare(Uri.fromFile(source))

        val invalidSelections = listOf(
            emptyList<Int>(),
            listOf(99),
            listOf(0, 99),
            listOf(0, 2),
            listOf(2),
            listOf(0, 3)
        )
        for (indices in invalidSelections) {
            val error = runCatching {
                importRepository.buildChart(
                    prepared = prepared,
                    trackIndices = indices,
                    mode = ChartMode.POLYPHONIC
                )
            }.exceptionOrNull()
            assertTrue("indices=$indices error=$error", error is MidiImportError.NoNotes)
            assertEquals(MidiImportError.NO_NOTES_MESSAGE, error?.message)
        }
    }

    private fun buildPolyphonicMidi(): ByteArray {
        val rightHand = ByteArrayOutputStream().apply {
            writeMidiTrackName("Piano RH")
            writeTempo()
            writeMidiNoteOn(0, 60)
            writeMidiNoteOn(0, 64)
            writeMidiNoteOn(0, 67)
            writeMidiNoteOff(480, 60)
            writeMidiNoteOff(0, 64)
            writeMidiNoteOff(0, 67)
            writeMidiNoteOn(0, 62)
            writeMidiNoteOn(0, 65)
            writeMidiNoteOn(0, 69)
            writeMidiNoteOff(480, 62)
            writeMidiNoteOff(0, 65)
            writeMidiNoteOff(0, 69)
            writeEndOfTrack()
        }.toByteArray()

        val leftHand = ByteArrayOutputStream().apply {
            writeMidiTrackName("Piano LH")
            writeMidiNoteOn(0, 48)
            writeMidiNoteOff(480, 48)
            writeMidiNoteOn(0, 50)
            writeMidiNoteOff(480, 50)
            writeEndOfTrack()
        }.toByteArray()

        val drums = ByteArrayOutputStream().apply {
            writeMidiTrackName("Drums")
            writeMidiNoteOn(0, 36, channel = 9)
            writeMidiNoteOff(480, 36, channel = 9)
            writeEndOfTrack()
        }.toByteArray()

        val unplayable = ByteArrayOutputStream().apply {
            writeMidiTrackName("Ghost")
            writeMidiNoteOn(0, 72)
            writeMidiNoteOff(0, 72)
            writeEndOfTrack()
        }.toByteArray()

        val output = ByteArrayOutputStream()
        output.write("MThd".toByteArray(StandardCharsets.US_ASCII))
        writeInt(output, 6)
        writeShort(output, 1) // format 1
        writeShort(output, 4) // four tracks
        writeShort(output, 480) // PPQ
        listOf(rightHand, leftHand, drums, unplayable).forEach { trackBytes ->
            output.write("MTrk".toByteArray(StandardCharsets.US_ASCII))
            writeInt(output, trackBytes.size)
            output.write(trackBytes)
        }
        return output.toByteArray()
    }

    private fun ByteArrayOutputStream.writeMidiTrackName(name: String) {
        val payload = name.toByteArray(StandardCharsets.US_ASCII)
        write(0x00)
        write(0xFF)
        write(0x03)
        writeVlq(payload.size)
        write(payload)
    }

    private fun ByteArrayOutputStream.writeTempo() {
        write(0x00)
        write(0xFF)
        write(0x51)
        write(0x03)
        write(0x07)
        write(0xA1)
        write(0x20)
    }

    private fun ByteArrayOutputStream.writeMidiNoteOn(
        delta: Int,
        midi: Int,
        velocity: Int = 100,
        channel: Int = 0
    ) {
        writeVlq(delta)
        write(0x90 or channel)
        write(midi)
        write(velocity)
    }

    private fun ByteArrayOutputStream.writeMidiNoteOff(
        delta: Int,
        midi: Int,
        channel: Int = 0
    ) {
        writeVlq(delta)
        write(0x80 or channel)
        write(midi)
        write(0x40)
    }

    private fun ByteArrayOutputStream.writeEndOfTrack() {
        write(0x00)
        write(0xFF)
        write(0x2F)
        write(0x00)
    }

    private fun ByteArrayOutputStream.writeVlq(value: Int) {
        require(value >= 0)
        val encoded = mutableListOf(value and 0x7F)
        var remaining = value ushr 7
        while (remaining > 0) {
            encoded.add(0, (remaining and 0x7F) or 0x80)
            remaining = remaining ushr 7
        }
        encoded.forEach(::write)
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
