package com.keyvee.pianocoach.data

import com.keyvee.chart.Chart
import com.keyvee.chart.ChartNote

enum class SongDifficulty(val label: String) {
    EASY("Easy"),
    MEDIUM("Medium"),
    HARD("Hard")
}

data class BuiltInSong(
    val id: String,
    val title: String,
    val composer: String,
    val difficulty: SongDifficulty,
    val chart: Chart
) {
    val noteCount: Int get() = chart.notes.size
    val minMidi: Int get() = chart.notes.minOf { it.midi }
    val maxMidi: Int get() = chart.notes.maxOf { it.midi }
}

/**
 * Curated public-domain melodies bundled with the app.
 *
 * Built-ins are virtual catalog entries rather than Room rows. This keeps the
 * user's imported library independent, avoids a schema migration, and lets
 * them open immediately even on a fresh install.
 */
object BuiltInSongCatalog {
    private const val ID_PREFIX = "builtin-"

    val songs: List<BuiltInSong> = listOf(
        builtIn(
            slug = "ode-to-joy",
            title = "Ode to Joy",
            composer = "Ludwig van Beethoven",
            difficulty = SongDifficulty.EASY,
            stepMs = 520,
            midis = listOf(
                64, 64, 65, 67, 67, 65, 64, 62,
                60, 60, 62, 64, 64, 62, 62,
                64, 64, 65, 67, 67, 65, 64, 62,
                60, 60, 62, 64, 62, 60, 60
            )
        ),
        builtIn(
            slug = "twinkle-twinkle",
            title = "Twinkle, Twinkle, Little Star",
            composer = "Traditional",
            difficulty = SongDifficulty.EASY,
            stepMs = 500,
            midis = listOf(
                60, 60, 67, 67, 69, 69, 67,
                65, 65, 64, 64, 62, 62, 60,
                67, 67, 65, 65, 64, 64, 62,
                67, 67, 65, 65, 64, 64, 62,
                60, 60, 67, 67, 69, 69, 67,
                65, 65, 64, 64, 62, 62, 60
            )
        ),
        builtIn(
            slug = "mary-had-a-little-lamb",
            title = "Mary Had a Little Lamb",
            composer = "Traditional",
            difficulty = SongDifficulty.EASY,
            stepMs = 520,
            midis = listOf(
                64, 62, 60, 62, 64, 64, 64,
                62, 62, 62,
                64, 67, 67,
                64, 62, 60, 62, 64, 64, 64, 64,
                62, 62, 64, 62, 60
            )
        ),
        builtIn(
            slug = "fur-elise",
            title = "Für Elise",
            composer = "Ludwig van Beethoven",
            difficulty = SongDifficulty.MEDIUM,
            stepMs = 440,
            midis = listOf(
                76, 75, 76, 75, 76, 71, 74, 72, 69,
                60, 64, 69, 71, 64, 68, 71, 72,
                64, 76, 75, 76, 75, 76, 71, 74, 72, 69
            )
        ),
        builtIn(
            slug = "minuet-in-g",
            title = "Minuet in G",
            composer = "Christian Petzold",
            difficulty = SongDifficulty.MEDIUM,
            stepMs = 450,
            midis = listOf(
                74, 67, 69, 71, 72, 74, 67, 67,
                76, 72, 74, 76, 78, 79, 67, 67,
                72, 74, 72, 71, 69, 71, 72, 71,
                69, 67, 66, 67, 69, 67
            )
        ),
        builtIn(
            slug = "greensleeves",
            title = "Greensleeves",
            composer = "Traditional",
            difficulty = SongDifficulty.MEDIUM,
            stepMs = 470,
            midis = listOf(
                69, 72, 74, 76, 77, 76, 74, 71,
                67, 69, 71, 72, 69, 69, 68,
                69, 71, 72, 74, 76, 77, 76, 74, 71,
                72, 71, 69
            )
        ),
        builtIn(
            slug = "moonlight-sonata",
            title = "Moonlight Sonata",
            composer = "Ludwig van Beethoven",
            difficulty = SongDifficulty.HARD,
            stepMs = 360,
            midis = listOf(
                56, 61, 64, 61, 56, 61, 64, 61,
                56, 61, 64, 61, 56, 61, 64, 61,
                57, 61, 64, 61, 57, 61, 64, 61,
                56, 61, 64, 61, 56, 61, 64, 61
            )
        ),
        builtIn(
            slug = "pathetique-adagio",
            title = "Pathétique — Adagio",
            composer = "Ludwig van Beethoven",
            difficulty = SongDifficulty.HARD,
            stepMs = 400,
            midis = listOf(
                68, 72, 75, 74, 72, 70, 68,
                67, 68, 72, 75, 77, 75, 74, 72,
                70, 68, 67, 68, 70, 72, 75, 74, 72, 70, 68
            )
        ),
        builtIn(
            slug = "nocturne-op9-no2",
            title = "Nocturne Op. 9 No. 2",
            composer = "Frédéric Chopin",
            difficulty = SongDifficulty.HARD,
            stepMs = 380,
            midis = listOf(
                70, 79, 77, 75, 74, 72, 70, 69,
                70, 72, 74, 75, 77, 79, 77, 75,
                74, 72, 70, 69, 70, 79, 77, 75,
                74, 72, 70
            )
        )
    )

    private val byId: Map<String, BuiltInSong> = songs.associateBy(BuiltInSong::id)

    fun song(songId: String): BuiltInSong? = byId[songId]

    fun chart(songId: String): Chart? = byId[songId]?.chart

    fun songsFor(difficulty: SongDifficulty): List<BuiltInSong> =
        songs.filter { it.difficulty == difficulty }

    fun isBuiltIn(songId: String): Boolean = byId.containsKey(songId)

    private fun builtIn(
        slug: String,
        title: String,
        composer: String,
        difficulty: SongDifficulty,
        stepMs: Long,
        midis: List<Int>
    ): BuiltInSong {
        require(midis.isNotEmpty()) { "$title must contain notes" }
        val chart = Chart(
            songId = ID_PREFIX + slug,
            title = title,
            sourceFile = "$slug.mid",
            trackIndex = 0,
            trackName = composer,
            notes = midis.mapIndexed { index, midi ->
                ChartNote(
                    index = index,
                    midi = midi,
                    expectedMidis = listOf(midi),
                    startMs = index * stepMs,
                    durationMs = (stepMs * 0.85).toLong(),
                    velocity = 88
                )
            }
        )
        return BuiltInSong(
            id = chart.songId,
            title = title,
            composer = composer,
            difficulty = difficulty,
            chart = chart
        )
    }
}
