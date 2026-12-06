package com.keyvee.pianocoach.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.BuiltInSong
import com.keyvee.pianocoach.data.BuiltInSongCatalog
import com.keyvee.pianocoach.data.SongDifficulty
import com.keyvee.pianocoach.data.SongEntity
import com.keyvee.pianocoach.di.LocalAppContainer
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(
    onImport: () -> Unit,
    onOpenSong: (songId: String) -> Unit
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val dataLayer = container?.dataLayer ?: remember(context.applicationContext) {
        AppDataLayer.getInstance(context)
    }
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.Factory(dataLayer)
    )
    val songs by libraryViewModel.songs.collectAsStateWithLifecycle()
    val errorMessage by libraryViewModel.errorMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var pendingDelete by remember { mutableStateOf<SongEntity?>(null) }

    LaunchedEffect(errorMessage) {
        val message = errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        libraryViewModel.clearError()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (songs == null) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        } else {
            LibraryContent(
                builtInSongs = libraryViewModel.builtInSongs,
                userSongs = songs.orEmpty(),
                onImport = onImport,
                onOpenSong = onOpenSong,
                onDeleteSong = { pendingDelete = it }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )
    }

    pendingDelete?.let { song ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete song?") },
            text = {
                Text(
                    "“${song.title}” will be removed from this device. " +
                        "This can’t be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        libraryViewModel.deleteSong(song.id)
                        pendingDelete = null
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Keep")
                }
            }
        )
    }
}

@Composable
internal fun LibraryContent(
    builtInSongs: List<BuiltInSong>,
    userSongs: List<SongEntity>,
    onImport: () -> Unit,
    onOpenSong: (String) -> Unit,
    onDeleteSong: (SongEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("library_list"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = 28.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Choose a song",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Nine playable built-in excerpts plus your own MIDI imports.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onImport,
                    modifier = Modifier.testTag("library_import")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Import")
                }
            }
        }

        item {
            SectionHeader(
                title = "Built-in songs",
                detail = "3 easy · 3 medium · 3 hard"
            )
        }

        SongDifficulty.entries.forEach { difficulty ->
            item(key = "difficulty-${difficulty.name}") {
                DifficultyHeader(difficulty)
            }
            val songs = builtInSongs.filter { it.difficulty == difficulty }
            items(songs, key = BuiltInSong::id) { song ->
                BuiltInSongCard(
                    song = song,
                    onOpen = { onOpenSong(song.id) }
                )
            }
        }

        item {
            SectionHeader(
                title = "Your songs",
                detail = if (userSongs.isEmpty()) {
                    "Import your own .mid or .midi file"
                } else {
                    if (userSongs.size == 1) "1 imported song" else {
                        "${userSongs.size} imported songs"
                    }
                }
            )
        }

        if (userSongs.isEmpty()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_user_songs_empty")
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Your imports will appear here",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Use Import to add a MIDI file from this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(userSongs, key = SongEntity::id) { song ->
                UserSongCard(
                    song = song,
                    onOpen = { onOpenSong(song.id) },
                    onDelete = { onDeleteSong(song) }
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, detail: String) {
    Column(
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DifficultyHeader(difficulty: SongDifficulty) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("library_difficulty_${difficulty.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        DifficultyChip(difficulty)
        Text(
            text = when (difficulty) {
                SongDifficulty.EASY -> "Short, stepwise melodies"
                SongDifficulty.MEDIUM -> "Broader range and faster motion"
                SongDifficulty.HARD -> "Accidentals, arpeggios and longer phrases"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun BuiltInSongCard(
    song: BuiltInSong,
    onOpen: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("library_builtin_${song.chart.songId.removePrefix("builtin-")}"),
        onClick = onOpen,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = song.composer,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${noteCountLabel(song.noteCount)} · " +
                        "${pianoRangeLabel(song.minMidi, song.maxMidi)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            DifficultyChip(song.difficulty)
        }
    }
}

@Composable
private fun UserSongCard(
    song: SongEntity,
    onOpen: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onOpen
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 14.dp, end = 12.dp, bottom = 8.dp)
        ) {
            Text(
                text = song.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            if (!song.trackName.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song.trackName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "${noteCountLabel(song.noteCount)} · " +
                    "imported ${formatImportedDate(song.importedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDelete) {
                    Text("Delete")
                }
            }
        }
    }
}

@Composable
private fun DifficultyChip(difficulty: SongDifficulty) {
    val (container, content) = when (difficulty) {
        SongDifficulty.EASY -> MaterialTheme.colorScheme.primaryContainer to
            MaterialTheme.colorScheme.onPrimaryContainer
        SongDifficulty.MEDIUM -> MaterialTheme.colorScheme.secondaryContainer to
            MaterialTheme.colorScheme.onSecondaryContainer
        SongDifficulty.HARD -> MaterialTheme.colorScheme.tertiaryContainer to
            MaterialTheme.colorScheme.onTertiaryContainer
    }
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = difficulty.label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

private fun noteCountLabel(noteCount: Int): String =
    if (noteCount == 1) "1 note" else "$noteCount notes"

private fun pianoRangeLabel(minMidi: Int, maxMidi: Int): String =
    "${midiLabel(minMidi)}–${midiLabel(maxMidi)}"

private fun midiLabel(midi: Int): String {
    val names = arrayOf(
        "C", "C#", "D", "D#", "E", "F",
        "F#", "G", "G#", "A", "A#", "B"
    )
    val clamped = midi.coerceIn(0, 127)
    return "${names[clamped % 12]}${clamped / 12 - 1}"
}

private fun formatImportedDate(importedAt: Long): String =
    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(importedAt))
