package com.keyvee.pianocoach.ui.lab

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keyvee.detector.engine.DetectorConfig
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioRecordFactory
import com.keyvee.pianocoach.audio.DefaultDetectorSessionFactory
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.audio.DetectorSessionSettings
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.di.LocalAppContainer
import com.keyvee.pianocoach.lab.LabActions
import com.keyvee.pianocoach.lab.LabAnalysisUi
import com.keyvee.pianocoach.lab.LabCalibrationStage
import com.keyvee.pianocoach.lab.LabExportShare
import com.keyvee.pianocoach.lab.LabExporter
import com.keyvee.pianocoach.lab.LabExporterImpl
import com.keyvee.pianocoach.lab.LabLabel
import com.keyvee.pianocoach.lab.LabMonitorStatus
import com.keyvee.pianocoach.lab.LabRecorderSessionFactory
import com.keyvee.pianocoach.lab.LabSequence
import com.keyvee.pianocoach.lab.LabUiState
import com.keyvee.pianocoach.lab.LabViewModel
import com.keyvee.pianocoach.lab.defaultLabRecorderSessionFactory
import com.keyvee.pianocoach.lab.labRecorderSessionFactoryFrom
import com.keyvee.pianocoach.lab.labMidiName
import com.keyvee.pianocoach.lab.labMidiNames
import com.keyvee.practice.PracticePhase
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/**
 * Public entry point used by AppNavHost.
 *
 * The main container can pass its shared [AudioCaptureFactory] and detector /
 * lab factories. Defaults keep the screen usable before that wiring lands, and
 * the process-wide capture lease still prevents a second microphone stream.
 */
@Composable
internal fun LabScreen(
    onBack: () -> Unit,
    audioCaptureFactory: AudioCaptureFactory? = null,
    detectorSessionFactory: DetectorSessionFactory? = null,
    recorderSessionFactory: LabRecorderSessionFactory? = null,
    exporter: LabExporter? = null
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val dataLayer = container?.dataLayer ?: remember(context.applicationContext) {
        AppDataLayer.getInstance(context)
    }
    val appSettings by dataLayer.settingsRepository.settings.collectAsStateWithLifecycle(
        initialValue = AppSettings()
    )
    val settingsRef = remember { AtomicReference(appSettings) }
    SideEffect { settingsRef.set(appSettings) }

    val baseConfig = remember { DetectorConfig() }
    val fallbackCaptureFactory = remember(context) {
        AudioRecordFactory(context)
    }
    val fallbackDetectorFactory = remember(baseConfig) {
        DefaultDetectorSessionFactory(baseConfig) {
            val current = settingsRef.get()
            DetectorSessionSettings.of(
                inputGain = current.inputGain,
                noteThresholdDb = current.noteThresholdDb
            )
        }
    }
    val fallbackRecorderFactory = remember(context) {
        defaultLabRecorderSessionFactory(context)
    }
    val fallbackExporter = remember(context) {
        LabExporterImpl(context)
    }
    val containerRecorderFactory = remember(container) {
        container?.let { appContainer ->
            labRecorderSessionFactoryFrom(appContainer::createLabRecorder)
        }
    }

    val resolvedCaptureFactory =
        audioCaptureFactory ?: container?.audioCaptureFactory ?: fallbackCaptureFactory
    val resolvedDetectorFactory =
        detectorSessionFactory ?: container?.detectorSessionFactory ?: fallbackDetectorFactory
    val resolvedRecorderFactory =
        recorderSessionFactory ?: containerRecorderFactory ?: fallbackRecorderFactory
    val resolvedExporter = exporter ?: container?.labExporter ?: fallbackExporter
    val factory = remember(
        resolvedCaptureFactory,
        resolvedDetectorFactory,
        resolvedRecorderFactory,
        resolvedExporter,
        dataLayer,
        baseConfig
    ) {
        LabViewModel.factory(
            audioCaptureFactory = resolvedCaptureFactory,
            detectorSessionFactory = resolvedDetectorFactory,
            settingsRepository = dataLayer.settingsRepository,
            songRepository = dataLayer.songRepository,
            recorderSessionFactory = resolvedRecorderFactory,
            exporter = resolvedExporter,
            deviceModel = Build.MODEL ?: "Android device",
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            detectorConfig = baseConfig
        )
    }
    val labViewModel: LabViewModel = viewModel(key = "lab", factory = factory)
    LabScreen(viewModel = labViewModel, onBack = onBack)
}

@Composable
internal fun LabScreen(
    viewModel: LabViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.onMicrophonePermissionResult(granted)
        if (granted) {
            viewModel.startMonitoring()
        }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.onLifecycleStart()
                Lifecycle.Event.ON_STOP -> viewModel.onLifecycleStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.onLifecycleStart()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onLifecycleStop()
        }
    }

    val actions = LabActions(
        onToggleMonitoring = {
            if (state.isMonitoring) {
                viewModel.stopMonitoring()
            } else if (
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                viewModel.startMonitoring()
            }
        },
        onRequestMicrophonePermission = {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        },
        onStartGuided = viewModel::startGuidedSequence,
        onRestartGuided = viewModel::restartGuided,
        onStopGuided = viewModel::stopGuided,
        onSelectSong = viewModel::selectSong,
        onRecordAudioChange = viewModel::setAudioRecordingEnabled,
        onLabel = viewModel::labelLast,
        onStartCalibration = viewModel::startCalibration,
        onRetryCalibrationChecks = viewModel::retryCalibrationChecks,
        onSaveThreshold = viewModel::saveCalibrationThreshold,
        onExport = viewModel::exportZip,
        onShare = { file ->
            try {
                context.startActivity(LabExportShare.createChooser(context, file))
            } catch (error: Throwable) {
                viewModel.onShareError(
                    "Could not open the share sheet: " +
                        (error.message ?: "unknown error")
                )
            }
        },
        onClearLabData = viewModel::clearLabData
    )

    LabScreenContent(
        state = state,
        actions = actions,
        onBack = onBack
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LabScreenContent(
    state: LabUiState,
    actions: LabActions,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Lab / Test")
                        Text(
                            text = "Not part of normal practice",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .testTag("lab_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { LabWarningCard() }
            state.actionMessage?.let { message ->
                item { LabMessageCard(message) }
            }
            if (state.errorMessage != null || state.routeMessage != null) {
                item {
                    LabErrorCard(
                        state = state,
                        onRequestMicrophonePermission = actions.onRequestMicrophonePermission
                    )
                }
            }
            item {
                LiveMonitorCard(state = state, actions = actions)
            }
            item {
                GuidedTestCard(state = state, actions = actions)
            }
            item {
                CalibrationCard(state = state, actions = actions)
            }
            item {
                ExportCard(state = state, actions = actions)
            }
            item {
                LabPrivacyFooter()
            }
        }
    }
}

@Composable
private fun LabWarningCard() {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lab_warning"),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = Icons.Filled.Build,
                contentDescription = null
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Lab / Test \u2014 not part of normal practice",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Developer microphone checks, guided detector tests, " +
                        "manual labels and local ZIP export. Nothing is uploaded.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun LabMessageCard(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LabErrorCard(
    state: LabUiState,
    onRequestMicrophonePermission: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = if (state.routeMessage != null) {
                        "Input route changed"
                    } else {
                        "Capture problem"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = state.errorMessage ?: state.routeMessage.orEmpty(),
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.routeMessage != null) {
                Text(
                    text = "Press Start monitoring to reopen the current microphone route.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (state.permissionDenied) {
                Button(
                    onClick = onRequestMicrophonePermission,
                    modifier = Modifier.testTag("lab_permission_button")
                ) {
                    Text("Allow microphone")
                }
            }
        }
    }
}

@Composable
private fun LiveMonitorCard(
    state: LabUiState,
    actions: LabActions
) {
    LabCard(
        title = "Live monitor",
        trailing = {
            StatusPill(
                text = when (state.monitorStatus) {
                    LabMonitorStatus.STOPPED -> "STOPPED"
                    LabMonitorStatus.STARTING -> "STARTING"
                    LabMonitorStatus.RUNNING -> "LIVE"
                    LabMonitorStatus.ERROR -> "ERROR"
                },
                error = state.monitorStatus == LabMonitorStatus.ERROR
            )
        }
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = actions.onToggleMonitoring,
                modifier = Modifier.testTag("lab_monitor_toggle")
            ) {
                Text(if (state.isMonitoring) "Stop monitoring" else "Start monitoring")
            }
        }
        Text(
            text = when {
                state.isMonitoring && state.sampleRate > 0 ->
                    "${state.sampleRate} Hz \u00b7 ${state.audioSource}"

                state.isMonitoring -> "Opening microphone\u2026"
                else -> "Microphone is off. Start monitoring to run tests."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("lab_monitor_status")
        )

        InputLevelMeter(state.inputLevelDb)
        MetricRow(
            listOf(
                "Noise floor" to formatDbUnit(state.noiseFloorDb),
                "Expected" to labMidiNames(state.expectedMidis),
                "Best" to (state.bestMidi?.let(::labMidiName) ?: "\u2014")
            )
        )
        Text(
            text = "Expected ${labMidiNames(state.expectedMidis)} \u00b7 " +
                "heard ${labMidiNames(state.detectedMidis)} \u00b7 " +
                "missing ${labMidiNames(state.missingMidis)} \u00b7 " +
                "extra ${labMidiNames(state.extraMidis)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("lab_live_sets")
        )
        Text(
            text = "Detected note count ${state.noteCount} \u00b7 " +
                "chord size ${state.chordSize}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.testTag("lab_live_counts")
        )
        MetricRow(
            listOf(
                "Expected score" to formatDbUnit(state.expectedScoreDb),
                "Best score" to formatDbUnit(state.bestScoreDb),
                "Onset" to if (state.onset) "Yes" else "No"
            )
        )
        MetricRow(
            listOf(
                "Events" to state.eventCount.toString(),
                "Audio clips" to state.clipCount.toString(),
                "Recorder" to if (state.audioRecordingEnabled) "On" else "Off"
            )
        )

        HorizontalDivider()
        Text(
            text = "Last 20 analyses",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        if (state.analyses.isEmpty()) {
            Text(
                text = "Play a note or chord to populate the analysis log.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("lab_analyses_empty")
            )
        } else {
            Column(
                modifier = Modifier.testTag("lab_analyses"),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                state.analyses.forEachIndexed { index, analysis ->
                    if (index > 0) HorizontalDivider()
                    AnalysisRow(analysis)
                }
            }
        }
    }
}

@Composable
private fun InputLevelMeter(levelDb: Double) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Input level",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = formatDbfs(levelDb),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("lab_input_level")
            )
        }
        LinearProgressIndicator(
            progress = { meterFraction(levelDb) },
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
        )
    }
}

@Composable
private fun AnalysisRow(analysis: LabAnalysisUi) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .testTag("lab_analysis_row_${analysis.id}"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = "#${analysis.id} \u00b7 ${analysis.timestampMs} ms \u00b7 " +
                analysis.decision,
            style = MaterialTheme.typography.labelMedium,
            color = decisionColor(analysis.decision),
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Expected ${labMidiNames(analysis.expectedMidis)} \u2192 " +
                "heard ${labMidiNames(analysis.detectedMidis)} " +
                "\u00b7 best ${analysis.bestMidi?.let(::labMidiName) ?: "\u2014"} " +
                "\u00b7 note count ${analysis.noteCount} " +
                "\u00b7 chord size ${analysis.chordSize}",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("lab_analysis_sets_${analysis.id}")
        )
        Text(
            text = "missing ${labMidiNames(analysis.missingMidis)} \u00b7 " +
                "extra ${labMidiNames(analysis.extraMidis)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("lab_analysis_missing_extra_${analysis.id}")
        )
        Text(
            text = "expected ${formatDb(analysis.expectedScoreDb)} dB \u00b7 " +
                "best ${formatDb(analysis.bestScoreDb)} dB \u00b7 " +
                "noise ${formatDb(analysis.noiseFloorDb)} dB \u00b7 " +
                "onset ${if (analysis.onset) "yes" else "no"} \u00b7 " +
                "${formatDb(analysis.latencyMs)} ms",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuidedTestCard(
    state: LabUiState,
    actions: LabActions
) {
    LabCard(title = "Guided test") {
        Text(
            text = "Runs the same DetectorSession and WaitModePracticeEngine path " +
                "used by practice. Start a sequence, play the expected key, then " +
                "label the result.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            LabSequence.entries.forEach { sequence ->
                FilterChip(
                    selected = state.guided?.sequence == sequence,
                    onClick = { actions.onStartGuided(sequence) },
                    label = { Text(sequence.label) },
                    modifier = Modifier.testTag(sequenceTestTag(sequence))
                )
            }
        }

        SongPicker(
            state = state,
            onSelectSong = actions.onSelectSong
        )

        val guided = state.guided
        if (guided != null && !guided.calibration) {
            HorizontalDivider()
            val completed = guided.completed || guided.phase == PracticePhase.COMPLETE
            val stepNumber = if (completed) {
                guided.totalSteps
            } else {
                (guided.stepIndex + 1).coerceIn(1, guided.totalSteps.coerceAtLeast(1))
            }
            Text(
                text = guided.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Note $stepNumber / ${guided.totalSteps} \u00b7 " +
                    "expected ${labMidiNames(guided.expectedMidis)} \u00b7 " +
                    "chord size ${guided.expectedMidis.distinct().size} \u00b7 " +
                    phaseLabel(guided.phase),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("lab_guided_progress")
            )
            val lastEvent = state.lastEvent
            if (guided.phase == PracticePhase.WRONG && lastEvent != null) {
                Text(
                    text = "Heard ${labMidiNames(lastEvent.detectedMidis)} \u00b7 " +
                        "missing ${labMidiNames(lastEvent.missingMidis)} \u00b7 " +
                        "extra ${labMidiNames(lastEvent.extraMidis)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("lab_guided_hint")
                )
            }
            val toneRecall = if (guided.toneTotal > 0) {
                "${guided.toneCorrect} / ${guided.toneTotal}"
            } else {
                "not evaluated yet"
            }
            Text(
                text = "First-try ${guided.firstTryCorrect} \u00b7 " +
                    "wrong ${guided.wrongAttempts} \u00b7 " +
                    "chord-tone $toneRecall",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("lab_guided_metrics")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = actions.onRestartGuided,
                    modifier = Modifier.testTag("lab_restart_guided")
                ) {
                    Text("Restart test")
                }
                TextButton(
                    onClick = actions.onStopGuided,
                    modifier = Modifier.testTag("lab_stop_guided")
                ) {
                    Text("Stop test")
                }
            }
        }

        HorizontalDivider()
        Text(
            text = "Label the last detection",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = if (state.lastLabel != null) {
                "Labeled: " + labelText(state.lastLabel)
            } else if (state.canLabel) {
                "Choose the label that matches what you played."
            } else {
                "Start monitoring and detect an event to enable labels."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("lab_label_status")
        )
        state.lastEvent?.let { event ->
            Text(
                text = "Last detection: expected " +
                    "${labMidiNames(event.expectedMidis)} \u00b7 heard " +
                    "${labMidiNames(event.detectedMidis)} \u00b7 missing " +
                    "${labMidiNames(event.missingMidis)} \u00b7 extra " +
                    "${labMidiNames(event.extraMidis)} \u00b7 note count " +
                    "${event.noteCount} \u00b7 chord size ${event.chordSize}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("lab_last_event_sets")
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            LABEL_OPTIONS.forEach { option ->
                OutlinedButton(
                    onClick = { actions.onLabel(option.label) },
                    enabled = state.canLabel,
                    modifier = Modifier.testTag(option.testTag)
                ) {
                    Text(option.text)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Record audio clips",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Stores 1.5 s before and after each detection. Off by default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = state.audioRecordingEnabled,
                onCheckedChange = actions.onRecordAudioChange,
                modifier = Modifier.testTag("lab_record_audio")
            )
        }
    }
}

@Composable
private fun SongPicker(
    state: LabUiState,
    onSelectSong: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedTitle = state.songs
        .firstOrNull { it.id == state.selectedSongId }
        ?.title
        ?: "No songs imported"
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = state.songs.isNotEmpty(),
            modifier = Modifier.testTag("lab_song_picker")
        ) {
            Text(
                text = "First 20 notes: $selectedTitle",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            state.songs.forEach { song ->
                DropdownMenuItem(
                    text = { Text(song.title) },
                    onClick = {
                        onSelectSong(song.id)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun CalibrationCard(
    state: LabUiState,
    actions: LabActions
) {
    val calibration = state.calibration
    LabCard(title = "Calibration") {
        Text(
            text = "Measures 2 seconds of silence with the detector's " +
                "NoiseFloorTracker and FFT, then checks the single notes " +
                "C4 / E4 / G4 / C5. Calibration never grades chords.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = actions.onStartCalibration,
                enabled = calibration.stage != LabCalibrationStage.MEASURING_SILENCE,
                modifier = Modifier.testTag("lab_calibration_start")
            ) {
                Text(
                    if (calibration.stage == LabCalibrationStage.MEASURING_SILENCE) {
                        "Measuring\u2026"
                    } else {
                        "Measure 2 s silence"
                    }
                )
            }
            if (
                calibration.stage == LabCalibrationStage.CHECKS ||
                calibration.stage == LabCalibrationStage.COMPLETE
            ) {
                OutlinedButton(
                    onClick = actions.onRetryCalibrationChecks,
                    modifier = Modifier.testTag("lab_calibration_retry")
                ) {
                    Text("Retry checks")
                }
            }
        }
        if (calibration.stage == LabCalibrationStage.MEASURING_SILENCE) {
            LinearProgressIndicator(
                progress = { calibration.progress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            )
            Text(
                text = "Stay quiet \u00b7 " +
                    "${(calibration.progress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        MetricRow(
            listOf(
                "Silence level" to formatDbfs(calibration.silenceLevelDb),
                "Noise floor" to formatDbUnit(calibration.noiseFloorDb),
                "Suggested T_NOTE" to formatDbUnit(
                    calibration.suggestedThresholdDb?.toDouble()
                )
            )
        )

        HorizontalDivider()
        val currentExpected = state.guided
            ?.takeIf { it.calibration && it.phase == PracticePhase.LISTENING }
            ?.expectedMidis
            .orEmpty()
        calibration.checks.forEach { check ->
            val active = check.midi in currentExpected
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (active) "${check.noteName} \u25c0" else check.noteName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                )
                Text(
                    text = check.scoreDb?.let { formatDbUnit(it) } ?: "\u2014",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (check.scoreDb != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        Text(
            text = "Current saved T_NOTE: " + formatDbUnit(
                state.currentNoteThresholdDb.toDouble()
            ) + " \u00b7 saved overrides apply to new monitoring sessions.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(
            onClick = actions.onSaveThreshold,
            enabled = calibration.suggestedThresholdDb != null,
            modifier = Modifier.testTag("lab_calibration_save")
        ) {
            Text(
                calibration.suggestedThresholdDb?.let {
                    "Save T_NOTE = " + formatDbUnit(it.toDouble())
                } ?: "Save T_NOTE"
            )
        }
        calibration.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("lab_calibration_message")
            )
        }
    }
}

@Composable
private fun ExportCard(
    state: LabUiState,
    actions: LabActions
) {
    LabCard(title = "Export") {
        Text(
            text = "${state.eventCount} event(s), ${state.clipCount} audio clip(s). " +
                "The ZIP contains session.json plus audio/NNNN.wav.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (state.export.inProgress) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = actions.onExport,
                enabled = state.canExport && !state.export.inProgress,
                modifier = Modifier.testTag("lab_export")
            ) {
                Text("Export ZIP")
            }
            OutlinedButton(
                onClick = {
                    state.export.file?.let(actions.onShare)
                },
                enabled = state.export.file != null,
                modifier = Modifier.testTag("lab_share")
            ) {
                Text("Share ZIP")
            }
            TextButton(
                onClick = actions.onClearLabData,
                modifier = Modifier.testTag("lab_clear_data")
            ) {
                Text("Clear lab data")
            }
        }
        val status = state.export.error ?: state.export.status
        if (status != null) {
            Text(
                text = status,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.export.error != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.testTag("lab_export_status")
            )
        }
        state.export.fileName?.let { fileName ->
            Text(
                text = fileName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Text(
            text = "Export stops capture and the recorder first. Sharing uses the " +
                "Android share sheet; the app never uploads anything itself.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LabPrivacyFooter() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "Privacy",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "No INTERNET permission. Audio is processed on this device. " +
                "Normal practice does not record audio, and lab clips are written " +
                "only while Record audio clips is on.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun LabCard(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun MetricRow(items: List<Pair<String, String>>) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items.forEach { (label, value) ->
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label.uppercase(Locale.ROOT),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        repeat((3 - items.size).coerceAtLeast(0)) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun StatusPill(text: String, error: Boolean) {
    Surface(
        color = if (error) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        contentColor = if (error) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        },
        shape = CircleShape
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun meterFraction(levelDb: Double): Float =
    ((levelDb.coerceIn(-90.0, 0.0) + 90.0) / 90.0).toFloat()

private fun formatDb(value: Double): String =
    String.format(Locale.ROOT, "%.1f", value)

private fun formatDbUnit(value: Double?): String =
    value?.let { formatDb(it) + " dB" } ?: "\u2014"

private fun formatDbfs(value: Double?): String =
    value?.let { formatDb(it) + " dBFS" } ?: "\u2014"

private fun decisionColor(decision: String): Color = when (decision.uppercase(Locale.ROOT)) {
    "CORRECT" -> Color(0xFF2FE0C0)
    "WRONG" -> Color(0xFFFFC531)
    else -> Color(0xFFC9C0E8)
}

private fun phaseLabel(phase: PracticePhase): String = when (phase) {
    PracticePhase.IDLE -> "Ready"
    PracticePhase.FALLING -> "Get ready"
    PracticePhase.LISTENING -> "Listening\u2026"
    PracticePhase.WRONG -> "Wrong note \u2014 try again"
    PracticePhase.PAUSED -> "Paused"
    PracticePhase.COMPLETE -> "Complete"
}

private fun sequenceTestTag(sequence: LabSequence): String =
    "lab_sequence_" + sequence.name.lowercase(Locale.ROOT)

private fun labelText(label: LabLabel): String = when (label) {
    LabLabel.CORRECT -> "Correct"
    LabLabel.FALSE_POSITIVE -> "False positive"
    LabLabel.FALSE_NEGATIVE -> "False negative"
    LabLabel.WRONG_NOTE -> "Wrong note"
    LabLabel.UNSURE -> "Unsure"
}

private data class LabelOption(
    val label: LabLabel,
    val text: String,
    val testTag: String
)

private val LABEL_OPTIONS = listOf(
    LabelOption(LabLabel.CORRECT, "Correct", "lab_label_correct"),
    LabelOption(LabLabel.FALSE_POSITIVE, "False positive", "lab_label_false_positive"),
    LabelOption(LabLabel.FALSE_NEGATIVE, "False negative", "lab_label_false_negative"),
    LabelOption(LabLabel.WRONG_NOTE, "Wrong note", "lab_label_wrong_note"),
    LabelOption(LabLabel.UNSURE, "Unsure", "lab_label_unsure")
)
