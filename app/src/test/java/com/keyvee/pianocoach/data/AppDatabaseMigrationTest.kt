package com.keyvee.pianocoach.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDatabaseMigrationTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DATABASE_NAME)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(DATABASE_NAME)
    }

    @Test
    fun `migration from version 1 preserves sessions with zero tone defaults`() = runTest {
        createVersionOneDatabase(context.getDatabasePath(DATABASE_NAME))

        val database = Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            DATABASE_NAME
        )
            .allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()

        try {
            val dao = database.practiceSessionDao()
            val migrated = requireNotNull(dao.getById("legacy-session"))
            assertEquals("legacy-song", migrated.songId)
            assertEquals(10, migrated.totalNotes)
            assertEquals(7, migrated.firstTryCorrect)
            assertEquals(3, migrated.wrongAttempts)
            assertEquals(0, migrated.toneCorrect)
            assertEquals(0, migrated.toneTotal)

            val chordSession = PracticeSessionEntity(
                id = "chord-session",
                songId = "legacy-song",
                startedAt = 200L,
                completedAt = 300L,
                totalNotes = 4,
                firstTryCorrect = 3,
                wrongAttempts = 1,
                toneCorrect = 8,
                toneTotal = 9
            )
            dao.insert(chordSession)
            dao.update(chordSession.copy(toneCorrect = 9, toneTotal = 9))

            val sessions = dao.observeForSong("legacy-song").first()
            assertEquals(2, sessions.size)
            assertEquals(
                chordSession.copy(toneCorrect = 9, toneTotal = 9),
                sessions.first { it.id == "chord-session" }
            )
        } finally {
            database.close()
        }
    }

    private fun createVersionOneDatabase(file: File) {
        file.parentFile?.mkdirs()
        val database = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `songs` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `fileName` TEXT NOT NULL,
                    `trackName` TEXT,
                    `importedAt` INTEGER NOT NULL,
                    `noteCount` INTEGER NOT NULL,
                    `minMidi` INTEGER NOT NULL,
                    `maxMidi` INTEGER NOT NULL,
                    `chartJson` TEXT NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `practice_sessions` (
                    `id` TEXT NOT NULL,
                    `songId` TEXT NOT NULL,
                    `startedAt` INTEGER NOT NULL,
                    `completedAt` INTEGER,
                    `totalNotes` INTEGER NOT NULL,
                    `firstTryCorrect` INTEGER NOT NULL,
                    `wrongAttempts` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS room_master_table " +
                    "(id INTEGER PRIMARY KEY,identity_hash TEXT)"
            )
            database.execSQL(
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) " +
                    "VALUES(42, '$VERSION_ONE_IDENTITY_HASH')"
            )
            database.execSQL(
                "INSERT INTO practice_sessions " +
                    "(id, songId, startedAt, completedAt, totalNotes, " +
                    "firstTryCorrect, wrongAttempts) " +
                    "VALUES ('legacy-session', 'legacy-song', 100, 150, 10, 7, 3)"
            )
            database.version = 1
        } finally {
            database.close()
        }
    }

    private companion object {
        const val DATABASE_NAME = "keyvee-migration-test.db"
        const val VERSION_ONE_IDENTITY_HASH = "8965224e0b6a7a366c182582bfc854b3"
    }
}
