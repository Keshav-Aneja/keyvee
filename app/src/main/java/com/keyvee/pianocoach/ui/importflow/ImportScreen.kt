package com.keyvee.pianocoach.ui.importflow

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keyvee.chart.ChartMode
import com.keyvee.chart.MidiTrackInfo
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.MidiNoteNames
import com.keyvee.pianocoach.di.LocalAppContainer

private val MidiMimeTypes = arrayOf(
    "audio/midi",
    "audio/x-midi",
    "application/x-midi",
    "application/midi",
    "application/octet-stream",
    "*/*"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(
    onImported: (songId: String) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val dataLayer = container?.dataLayer ?: remember(context.applicationContext) {
        AppDataLayer.getInstance(context)
    }
    val importViewModel: ImportViewModel = viewModel(
        factory = ImportViewModel.Factory(dataLayer)
    )
    val uiState by importViewModel.uiState.collectAsStateWithLifecycle()

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            importViewModel.onFilePicked(uri)
        }
    }
    val pickFile = { filePicker.launch(MidiMimeTypes) }
    val cancelAndExit = {
        importViewModel.cancelImport()
        onCancel()
    }

    BackHandler {
        if (uiState !is ImportUiState.Saving && uiState !is ImportUiState.Saved) {
            cancelAndExit()
        }
    }

    val savedSongId = (uiState as? ImportUiState.Saved)?.songId
    LaunchedEffect(savedSongId) {
        if (savedSongId != null) {
            onImported(savedSongId)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import MIDI") },
                actions = {
                    if (uiState !is ImportUiState.Saving &&
                        uiState !is ImportUiState.Saved
                    ) {
                        TextButton(onClick = cancelAndExit) {
                            Text("Cancel")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            when (val state = uiState) {
                ImportUiState.Idle -> IdleImportContent(onChooseFile = pickFile)
                is ImportUiState.Loading -> LoadingImportContent(state.message)
                is ImportUiState.TrackPicker -> TrackPickerContent(
                    state = state,
                    onSelectMode = importViewModel::selectMode,
                    onSelectTrack = importViewModel::selectTrack,
                    onToggleTrack = importViewModel::togglePolyphonicTrack,
                    onChooseAnotherFile = pickFile,
                    onPreview = importViewModel::buildPreview
                )

                is ImportUiState.Preview -> PreviewContent(
                    state = state,
                    onBack = importViewModel::backToTracks,
                    onSave = importViewModel::save
                )

                is ImportUiState.Saving -> LoadingImportContent(
                    message = "Saving ${state.fileName}…"
                )

                is ImportUiState.Saved -> {
                    LoadingImportContent(message = "Song saved. Opening practice…")
                }

                is ImportUiState.Failed -> FailedImportContent(
                    message = state.message,
                    onChooseFile = pickFile
                )
            }
        }
    }
}

@Composable
private fun IdleImportContent(onChooseFile: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Choose a MIDI file",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Pick a .mid or .midi file. It stays on this device.",
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onChooseFile) {
            Text("Choose MIDI file")
        }
    }
}

@Composable
private fun LoadingImportContent(message: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(Modifier.size(48.dp))
        Spacer(Modifier.height(20.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun TrackPickerContent(
    state: ImportUiState.TrackPicker,
    onSelectMode: (ChartMode) -> Unit,
    onSelectTrack: (Int) -> Unit,
    onToggleTrack: (Int) -> Unit,
    onChooseAnotherFile: () -> Unit,
    onPreview: () -> Unit
) {
    val isPolyphonic = state.mode == ChartMode.POLYPHONIC
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "Import mode",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !isPolyphonic,
                onClick = { onSelectMode(ChartMode.MONOPHONIC) },
                label = { Text("Melody") }
            )
            FilterChip(
                selected = isPolyphonic,
                onClick = { onSelectMode(ChartMode.POLYPHONIC) },
                label = { Text("Full piano") }
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (isPolyphonic) {
                "Play the selected tracks together as chord steps."
            } else {
                "Practice the highest note of one track, one note at a time."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (isPolyphonic) "Choose piano tracks" else "Choose a melody track",
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.fileName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (isPolyphonic && state.tracks.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${state.selectedTrackIndices.size} of " +
                    "${state.tracks.size} tracks selected",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(12.dp))

        if (state.tracks.isEmpty()) {
            Text(
                text = "This file has no non-percussion tracks to practice.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(16.dp))
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.tracks, key = { it.index }) { track ->
                    TrackCard(
                        track = track,
                        selected = if (isPolyphonic) {
                            track.index in state.selectedTrackIndices
                        } else {
                            state.selectedTrackIndex == track.index
                        },
                        multiSelect = isPolyphonic,
                        onClick = {
                            if (isPolyphonic) {
                                onToggleTrack(track.index)
                            } else {
                                onSelectTrack(track.index)
                            }
                        }
                    )
                }
            }
        }

        if (state.message != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = onChooseAnotherFile
            ) {
                Text("Choose another")
            }
            val canPreview = if (isPolyphonic) {
                state.selectedTrackIndices.isNotEmpty()
            } else {
                val selectedTrack = state.tracks.firstOrNull {
                    it.index == state.selectedTrackIndex
                }
                selectedTrack != null && selectedTrack.noteCount > 0
            }
            Button(
                modifier = Modifier.weight(1f),
                enabled = canPreview,
                onClick = onPreview
            ) {
                Text("Preview")
            }
        }
    }
}

@Composable
private fun TrackCard(
    track: MidiTrackInfo,
    selected: Boolean,
    multiSelect: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (multiSelect) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onClick() }
                )
            } else {
                RadioButton(
                    selected = selected,
                    onClick = onClick
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp)
            ) {
                Text(
                    text = trackDisplayName(track),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = trackCountAndChannels(track),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = trackPitchSummary(track),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (track.noteCount == 0) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "No playable notes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewContent(
    state: ImportUiState.Preview,
    onBack: () -> Unit,
    onSave: () -> Unit
) {
    val isPolyphonic = state.mode == ChartMode.POLYPHONIC
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "Preview",
            style = MaterialTheme.typography.headlineSmall
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.fileName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        PreviewRow(
            "Mode",
            if (isPolyphonic) "Full piano (polyphonic)" else "Melody (monophonic)"
        )
        PreviewRow(
            "Tracks",
            if (state.tracks.size == 1) {
                trackDisplayName(state.tracks.single())
            } else {
                "${state.tracks.size} tracks"
            }
        )
        PreviewRow("Steps", state.preview.stepCount.toString())
        PreviewRow("Notes", state.preview.noteCount.toString())
        PreviewRow("Largest chord", state.preview.maxChordSize.toString())
        PreviewRow("Pitch range", state.preview.pitchRange)
        PreviewRow("Est. practice length", state.preview.estimatedLength)
        PreviewRow(
            "First ${state.preview.firstStepLabels.size} steps",
            state.preview.firstStepLabels.joinToString(" · ")
        )

        if (state.warning != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = state.warning,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
        if (state.errorMessage != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = state.errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(24.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                onClick = onBack
            ) {
                Text("Back")
            }
            Button(
                modifier = Modifier.weight(1f),
                onClick = onSave
            ) {
                Text("Save song")
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PreviewRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Text(
            modifier = Modifier.weight(0.4f),
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            modifier = Modifier.weight(0.6f),
            text = value,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
private fun FailedImportContent(
    message: String,
    onChooseFile: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Couldn’t import that file",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onChooseFile) {
            Text("Choose another MIDI file")
        }
    }
}

private fun trackDisplayName(track: MidiTrackInfo): String =
    track.name?.takeIf { it.isNotBlank() } ?: "Track ${track.index + 1}"

private fun trackCountAndChannels(track: MidiTrackInfo): String {
    val channelLabel = if (track.channels.isEmpty()) {
        "no channels"
    } else {
        val channels = track.channels.sorted().joinToString(", ") { (it + 1).toString() }
        if (track.channels.size == 1) "channel $channels" else "channels $channels"
    }
    val noteLabel = if (track.noteCount == 1) "1 note" else "${track.noteCount} notes"
    return "$noteLabel · $channelLabel"
}

private fun trackPitchSummary(track: MidiTrackInfo): String {
    val minMidi = track.minMidi
    val maxMidi = track.maxMidi
    val averageMidi = track.averageMidi
    if (minMidi == null || maxMidi == null || averageMidi == null) {
        return "No pitch range"
    }

    return "Range ${MidiNoteNames.rangeName(minMidi, maxMidi)} · " +
        "Avg ${MidiNoteNames.averageName(averageMidi)}"
}
