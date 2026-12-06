package com.keyvee.pianocoach.ui.practice

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.keyvee.chart.Chart
import com.keyvee.pianocoach.BuildConfig
import com.keyvee.pianocoach.audio.AudioCaptureError
import com.keyvee.pianocoach.audio.AudioCaptureFactory
import com.keyvee.pianocoach.audio.AudioRecordFactory
import com.keyvee.pianocoach.audio.DetectorSessionFactory
import com.keyvee.pianocoach.data.AppDataLayer
import com.keyvee.pianocoach.data.AppSettings
import com.keyvee.pianocoach.data.BuiltInSongCatalog
import com.keyvee.pianocoach.di.LocalAppContainer
import com.keyvee.pianocoach.ui.components.PianoKeyboard
import com.keyvee.pianocoach.ui.components.PianoLayout
import com.keyvee.pianocoach.ui.components.PianoWindow
import com.keyvee.pianocoach.ui.components.PracticeBackgroundBottom
import com.keyvee.pianocoach.ui.components.PracticeBackgroundTop
import com.keyvee.pianocoach.ui.components.PracticeHitLineColor
import com.keyvee.pianocoach.ui.components.practiceSuccessColor
import com.keyvee.pianocoach.ui.components.practiceSuccessContainerColor
import com.keyvee.pianocoach.ui.components.practiceWarningColor
import com.keyvee.pianocoach.ui.components.practiceWarningContainerColor
import com.keyvee.pianocoach.ui.theme.PianoCoachTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map

private const val DEFAULT_FALL_ANIMATION_MS = 450
private const val WRONG_HINT_DURATION_MS = 1_500L
private const val NO_DETECTION_HINT_DELAY_MS = 2_000L
private const val SUCCESS_LABEL_DURATION_MS = 700L

internal data class PracticeActions(
    val onCorrect: () -> Unit = {},
    val onWrong: () -> Unit = {},
    val onNone: () -> Unit = {},
    val onPause: () -> Unit = {},
    val onResume: () -> Unit = {},
    val onRestart: () -> Unit = {},
    val onSkip: () -> Unit = {},
    val onQuit: () -> Unit = {},
    val onScrubStart: () -> Unit = {},
    val onScrubTargetChange: (Int) -> Unit = {},
    val onScrubCommit: () -> Unit = {},
    val onScrubCancel: () -> Unit = {}
)

private data class FeedbackMessage(
    val text: String,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color,
    val tag: String
)

@Composable
fun PracticeScreen(
    songId: String,
    onExit: () -> Unit,
    onSettings: () -> Unit = {},
    audioCaptureFactory: AudioCaptureFactory? = null,
    detectorSessionFactory: DetectorSessionFactory? = null
) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val fallbackAudioCaptureFactory = remember(context.applicationContext) {
        AudioRecordFactory(context.applicationContext)
    }
    val resolvedAudioCaptureFactory = audioCaptureFactory
        ?: container?.audioCaptureFactory
        ?: fallbackAudioCaptureFactory
    val resolvedDetectorSessionFactory =
        detectorSessionFactory ?: container?.detectorSessionFactory
    val dataLayer = container?.dataLayer ?: remember(context.applicationContext) {
        AppDataLayer.getInstance(context)
    }
    val settingsFlow = remember(dataLayer) {
        dataLayer.settingsRepository.settings.map<AppSettings, AppSettings?> { it }
    }
    val appSettings by settingsFlow.collectAsStateWithLifecycle(initialValue = null)

    var chart by remember(songId) { mutableStateOf<Chart?>(null) }
    var loading by remember(songId) { mutableStateOf(true) }
    var errorMessage by remember(songId) { mutableStateOf<String?>(null) }

    LaunchedEffect(songId, dataLayer) {
        loading = true
        errorMessage = null
        chart = try {
            if (songId.isBlank() || songId == DemoPracticeChart.DEFAULT_SONG_ID) {
                DemoPracticeChart.create(songId)
            } else {
                BuiltInSongCatalog.chart(songId)
                    ?: dataLayer.songRepository.getChart(songId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        if (chart == null) {
            errorMessage = "We couldn't open this song. It may have been deleted."
        }
        loading = false
    }

    when {
        loading || (chart != null && appSettings == null) ->
            PracticeLoadingContent(onExit = onExit)
        else -> {
            val loadedChart = chart
            val loadedSettings = appSettings
            if (loadedChart != null && loadedSettings != null) {
                val songRepository = dataLayer.songRepository
                val factory = remember(
                    loadedChart.songId,
                    loadedSettings.fallSpeedMs,
                    songRepository,
                    resolvedAudioCaptureFactory,
                    resolvedDetectorSessionFactory
                ) {
                    PracticeViewModel.factory(
                        chart = loadedChart,
                        fallDurationMs = loadedSettings.fallSpeedMs.toLong(),
                        sessionWriter = { songRepository.saveSession(it) },
                        audioCaptureFactory = resolvedAudioCaptureFactory,
                        detectorSessionFactory = resolvedDetectorSessionFactory,
                        settingsProvider = { loadedSettings }
                    )
                }
                val practiceViewModel: PracticeViewModel = viewModel(
                    key = "practice-${loadedChart.songId}",
                    factory = factory
                )
                practiceViewModel.updateSettings(loadedSettings)
                PracticeScreen(
                    viewModel = practiceViewModel,
                    onExit = onExit,
                    onSettings = onSettings,
                    showNoteNames = loadedSettings.showNoteNames
                )
            } else if (loadedChart != null) {
                PracticeLoadingContent(onExit = onExit)
            } else {
                PracticeLoadErrorContent(
                    message = errorMessage.orEmpty(),
                    onExit = onExit
                )
            }
        }
    }
}

@Composable
private fun PracticeLoadingContent(onExit: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Loading song\u2026",
            style = MaterialTheme.typography.bodyLarge
        )
        Spacer(Modifier.height(20.dp))
        TextButton(onClick = onExit) {
            Text("Close")
        }
    }
}

@Composable
private fun PracticeLoadErrorContent(
    message: String,
    onExit: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            modifier = Modifier.size(40.dp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Song unavailable",
            style = MaterialTheme.typography.headlineSmall,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onExit) {
            Text("Back to library")
        }
    }
}

@Composable
internal fun PracticeScreen(
    viewModel: PracticeViewModel,
    onExit: () -> Unit,
    onSettings: () -> Unit = {},
    showNoteNames: Boolean = true
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val audioError by viewModel.audioError.collectAsStateWithLifecycle()
    val scrubState by viewModel.scrubState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START,
                Lifecycle.Event.ON_RESUME -> viewModel.startAudio()

                Lifecycle.Event.ON_PAUSE,
                Lifecycle.Event.ON_STOP,
                Lifecycle.Event.ON_DESTROY -> viewModel.onHostBackgrounded()

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onHostBackgrounded()
        }
    }

    PracticeScreenContent(
        state = state,
        actions = PracticeActions(
            onCorrect = viewModel::onCorrect,
            onWrong = viewModel::onWrong,
            onNone = viewModel::onNone,
            onPause = viewModel::pause,
            onResume = viewModel::resume,
            onRestart = viewModel::restart,
            onSkip = viewModel::skip,
            onQuit = { viewModel.quit(onExit) },
            onScrubStart = viewModel::beginScrub,
            onScrubTargetChange = viewModel::updateScrubTarget,
            onScrubCommit = viewModel::commitScrub,
            onScrubCancel = viewModel::cancelScrub
        ),
        onSettings = onSettings,
        showDebugControls = BuildConfig.DEBUG,
        showNoteNames = showNoteNames,
        fallAnimationMs = viewModel.fallDurationMs.toInt(),
        audioError = audioError,
        onRetryAudio = viewModel::retryAudio,
        scrubState = scrubState
    )
}

@Composable
internal fun PracticeScreenContent(
    state: PracticeUiState,
    actions: PracticeActions,
    onSettings: () -> Unit = {},
    showDebugControls: Boolean = false,
    showNoteNames: Boolean = true,
    fallAnimationMs: Int = DEFAULT_FALL_ANIMATION_MS,
    audioError: AudioCaptureError? = null,
    onRetryAudio: () -> Unit = {},
    scrubState: PracticeScrubUiState = PracticeScrubUiState()
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(PracticeBackgroundTop, PracticeBackgroundBottom)
                )
            )
            .safeDrawingPadding()
            .testTag("practice_screen")
    ) {
        val tablet = maxWidth >= 840.dp
        val compact = !tablet
        val screenPadding = if (tablet) {
            PaddingValues(horizontal = 20.dp, vertical = 10.dp)
        } else {
            PaddingValues(horizontal = 8.dp, vertical = 6.dp)
        }
        val keyboardHeight = if (tablet) {
            (maxHeight * 0.36f).coerceIn(132.dp, 196.dp)
        } else {
            (maxHeight * 0.34f).coerceIn(88.dp, 124.dp)
        }
        val chartExpectedMidis = state.notes.flatMap { note ->
            note.expectedMidis.ifEmpty { listOf(note.midi) }
        }
        val chartMinMidi = chartExpectedMidis.minOrNull() ?: 48
        val chartMaxMidi = chartExpectedMidis.maxOrNull() ?: 84
        val scrubNote = scrubState
            .takeIf { it.active }
            ?.let { scrub -> state.notes.getOrNull(scrub.targetIndex) }
        val displayNote = scrubNote ?: state.currentNote
        val currentExpectedMidis = (
            scrubNote
                ?.let { note -> note.expectedMidis.ifEmpty { listOf(note.midi) } }
                ?: state.expectedMidis.ifEmpty {
                    state.currentNote
                        ?.let { note -> note.expectedMidis.ifEmpty { listOf(note.midi) } }
                        .orEmpty()
                }
            )
            .distinct()
            .sorted()
        // A chord stays centered as a set; mono charts keep the historic highest-note anchor.
        val activeMidi = if (currentExpectedMidis.size > 1) {
            currentExpectedMidis[(currentExpectedMidis.size - 1) / 2]
        } else {
            displayNote?.midi
                ?: currentExpectedMidis.firstOrNull()
                ?: chartMinMidi
        }
        val chordWhiteCount = if (currentExpectedMidis.size > 1) {
            (currentExpectedMidis.first()..currentExpectedMidis.last())
                .count { PianoLayout.isWhiteKey(it) } + 2
        } else {
            15
        }
        // Widen for the whole active chord rather than clipping its outer tones.
        // Normal mono practice keeps the historic 29/15-key windows.
        val whiteKeyCount = if (tablet) {
            maxOf(29, chordWhiteCount.coerceAtMost(PianoLayout.whiteMidiCount()))
        } else {
            chordWhiteCount.coerceIn(15, PianoLayout.whiteMidiCount())
        }
        val keyboardWindow = remember(
            activeMidi,
            chartMinMidi,
            chartMaxMidi,
            whiteKeyCount,
            compact
        ) {
            PianoLayout.window(
                activeMidi = activeMidi,
                chartMinMidi = chartMinMidi,
                chartMaxMidi = chartMaxMidi,
                whiteKeyCount = whiteKeyCount,
                autoScroll = compact
            )
        }

        PracticeRuntime(
            state = state,
            actions = actions,
            tablet = tablet,
            compact = compact,
            keyboardHeight = keyboardHeight,
            keyboardWindow = keyboardWindow,
            screenPadding = screenPadding,
            onSettings = onSettings,
            showDebugControls = showDebugControls,
            showNoteNames = showNoteNames,
            fallAnimationMs = fallAnimationMs,
            audioError = audioError,
            onRetryAudio = onRetryAudio,
            scrubState = scrubState,
            displayExpectedMidis = currentExpectedMidis
        )
    }
}

@Composable
private fun PracticeRuntime(
    state: PracticeUiState,
    actions: PracticeActions,
    tablet: Boolean,
    compact: Boolean,
    keyboardHeight: androidx.compose.ui.unit.Dp,
    keyboardWindow: PianoWindow,
    screenPadding: PaddingValues,
    onSettings: () -> Unit,
    showDebugControls: Boolean,
    showNoteNames: Boolean,
    fallAnimationMs: Int,
    audioError: AudioCaptureError?,
    onRetryAudio: () -> Unit,
    scrubState: PracticeScrubUiState,
    displayExpectedMidis: List<Int>
) {
    val fallProgress = remember { Animatable(1f) }
    var animatedStepIndex by remember { mutableIntStateOf(-1) }
    val hapticFeedback = LocalHapticFeedback.current
    var previousSnapshot by remember { mutableStateOf(state.snapshot) }
    var successMidis by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var successExpectedMidis by remember { mutableStateOf<List<Int>>(emptyList()) }
    val successAlpha = remember { Animatable(0f) }
    var successToken by remember { mutableIntStateOf(0) }
    var showSuccessLabel by remember { mutableStateOf(false) }
    var wrongHint by remember { mutableStateOf<String?>(null) }
    var lastWrongAttempts by remember { mutableIntStateOf(state.snapshot.wrongAttempts) }
    var hintStepIndex by remember { mutableIntStateOf(state.snapshot.stepIndex) }
    var showNoDetectionHint by remember { mutableStateOf(false) }

    LaunchedEffect(
        state.snapshot.stepIndex,
        state.snapshot.phase,
        state.completed
    ) {
        val phase = state.snapshot.phase
        val stepChanged = animatedStepIndex != state.snapshot.stepIndex
        if (stepChanged) animatedStepIndex = state.snapshot.stepIndex

        when {
            state.completed -> fallProgress.snapTo(1f)
            phase == com.keyvee.practice.PracticePhase.FALLING -> {
                if (stepChanged || fallProgress.value >= 1f) {
                    fallProgress.snapTo(0f)
                }
                fallProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = fallAnimationMs.coerceAtLeast(0),
                        easing = LinearOutSlowInEasing
                    )
                )
            }
            phase == com.keyvee.practice.PracticePhase.LISTENING ||
                phase == com.keyvee.practice.PracticePhase.WRONG -> {
                if (stepChanged && fallProgress.value < 1f) {
                    fallProgress.snapTo(1f)
                } else {
                    fallProgress.animateTo(1f, tween(durationMillis = 120))
                }
            }
            phase == com.keyvee.practice.PracticePhase.PAUSED -> Unit
            phase == com.keyvee.practice.PracticePhase.IDLE -> {
                if (stepChanged) fallProgress.snapTo(0f)
            }
            phase == com.keyvee.practice.PracticePhase.COMPLETE -> fallProgress.snapTo(1f)
        }
    }

    LaunchedEffect(state.snapshot) {
        val oldSnapshot = previousSnapshot
        val newSnapshot = state.snapshot
        val advanced = newSnapshot.stepIndex > oldSnapshot.stepIndex ||
            (newSnapshot.completed && !oldSnapshot.completed)
        if (advanced && oldSnapshot.phase != com.keyvee.practice.PracticePhase.PAUSED) {
            val completedIndex = if (newSnapshot.completed) {
                state.notes.lastIndex
            } else {
                oldSnapshot.stepIndex.coerceIn(state.notes.indices)
            }
            if (completedIndex in state.notes.indices) {
                val completedNote = state.notes[completedIndex]
                successExpectedMidis = completedNote.expectedMidis
                    .ifEmpty { listOf(completedNote.midi) }
                    .distinct()
                    .sorted()
                successMidis = successExpectedMidis.toSet()
                successToken++
                hapticFeedback.performHapticFeedback(
                    androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                )
            }
        }
        previousSnapshot = newSnapshot
    }

    LaunchedEffect(successToken) {
        if (successToken == 0) return@LaunchedEffect

        successAlpha.snapTo(1f)
        showSuccessLabel = true
        launch {
            successAlpha.animateTo(0f, tween(durationMillis = 450))
            successMidis = emptySet()
        }
        delay(SUCCESS_LABEL_DURATION_MS)
        showSuccessLabel = false
    }

    LaunchedEffect(state.snapshot.stepIndex, state.snapshot.wrongAttempts) {
        val newWrongAttempts = state.snapshot.wrongAttempts
        if (state.snapshot.stepIndex != hintStepIndex) {
            hintStepIndex = state.snapshot.stepIndex
            wrongHint = null
            lastWrongAttempts = newWrongAttempts
        }

        if (newWrongAttempts > lastWrongAttempts) {
            lastWrongAttempts = newWrongAttempts
            hapticFeedback.performHapticFeedback(
                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
            )
            val heard = state.snapshot.heardMidis
                .distinct()
                .sorted()
                .joinToString(", ") { midiToNoteName(it) }
                .ifBlank { "an unknown note" }
            val expectedHint = state.expectedMidis
                .distinct()
                .sorted()
                .joinToString(", ") { midiToNoteName(it) }
                .ifBlank { state.expectedNoteName }
            val hintDetails = buildList {
                if (state.missingMidis.isNotEmpty()) {
                    add(
                        "Missing " + state.missingMidis.distinct().sorted()
                            .joinToString(", ") { midiToNoteName(it) }
                    )
                }
                if (state.extraMidis.isNotEmpty()) {
                    add(
                        "Extra " + state.extraMidis.distinct().sorted()
                            .joinToString(", ") { midiToNoteName(it) }
                    )
                }
            }
            wrongHint = buildString {
                append("Heard ")
                append(heard)
                append(" \u2014 expected ")
                append(expectedHint)
                if (hintDetails.isNotEmpty()) {
                    append("; ")
                    append(hintDetails.joinToString("; "))
                }
            }
            delay(WRONG_HINT_DURATION_MS)
            wrongHint = null
        } else {
            lastWrongAttempts = newWrongAttempts
        }
    }

    LaunchedEffect(
        state.snapshot.stepIndex,
        state.snapshot.phase,
        state.snapshot.wrongAttempts,
        wrongHint
    ) {
        if (
            state.snapshot.phase == com.keyvee.practice.PracticePhase.LISTENING &&
            wrongHint == null &&
            !state.completed
        ) {
            showNoDetectionHint = false
            delay(NO_DETECTION_HINT_DELAY_MS)
            showNoDetectionHint = true
        } else {
            showNoDetectionHint = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(screenPadding)
    ) {
        val overlayVisible = (state.paused && !scrubState.active) ||
            (state.completed && !scrubState.active)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (overlayVisible) {
                        Modifier.clearAndSetSemantics { }
                    } else {
                        Modifier
                    }
                )
        ) {
            PracticeTopBar(
                state = state,
                tablet = tablet,
                onClose = actions.onQuit,
                onPause = actions.onPause,
                progressLabel = if (scrubState.active) {
                    val target = (scrubState.targetIndex + 1)
                        .coerceIn(1, state.totalSteps.coerceAtLeast(1))
                    "Note $target / ${state.totalSteps}"
                } else {
                    state.progressLabel
                }
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = if (tablet) 6.dp else 2.dp, bottom = 4.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    PracticeLaneScrubHost(
                        state = state,
                        scrubState = scrubState,
                        window = keyboardWindow,
                        fallProgress = fallProgress.value,
                        successMidi = successMidis.maxOrNull(),
                        successMidis = successMidis,
                        successAlpha = successAlpha.value,
                        compact = compact,
                        showNoteNames = showNoteNames,
                        onScrubStart = actions.onScrubStart,
                        onScrubTargetChange = actions.onScrubTargetChange,
                        onScrubCommit = actions.onScrubCommit,
                        onScrubCancel = actions.onScrubCancel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = if (tablet) 24.dp else 8.dp)
                            .height(3.dp)
                            .shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(50),
                                clip = false,
                                ambientColor = PracticeHitLineColor,
                                spotColor = PracticeHitLineColor
                            )
                            .background(PracticeHitLineColor, RoundedCornerShape(50))
                            .testTag("practice_hit_line")
                    )
                    Spacer(Modifier.height(if (tablet) 7.dp else 5.dp))
                    PianoKeyboard(
                        window = keyboardWindow,
                        expectedMidis = displayExpectedMidis.toSet(),
                        successMidi = if (scrubState.active) null else successMidis.maxOrNull(),
                        successAlpha = if (scrubState.active) 0f else successAlpha.value,
                        wrongFeedbackActive = !scrubState.active && wrongHint != null,
                        showNoteNames = showNoteNames,
                        successMidis = if (scrubState.active) emptySet() else successMidis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(keyboardHeight)
                    )
                }

                if (!scrubState.active) {
                    FeedbackOverlay(
                        state = state,
                        wrongHint = wrongHint,
                        showNoDetectionHint = showNoDetectionHint,
                        showSuccessLabel = showSuccessLabel,
                        successExpectedMidis = successExpectedMidis,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 6.dp, start = 12.dp, end = 12.dp)
                    )
                }
            }

            PracticeStatusStrip(
                state = state,
                tablet = tablet,
                expectedLabelOverride = if (scrubState.active) {
                    midiListToNoteNames(displayExpectedMidis).ifBlank { "\u2014" }
                } else {
                    null
                },
                statusLabelOverride = if (scrubState.active) "Reviewing" else null
            )

            if (showDebugControls) {
                DebugInputBar(
                    state = state,
                    actions = actions,
                    compact = compact
                )
            }
        }

        if (state.paused && !scrubState.active) {
            PauseOverlay(
                state = state,
                actions = actions,
                onSettings = onSettings,
                tablet = tablet
            )
        }

        if (state.completed && !scrubState.active) {
            CompletionOverlay(
                state = state,
                onReplay = actions.onRestart,
                onExit = actions.onQuit,
                tablet = tablet
            )
        }

        if (audioError != null) {
            AudioErrorBanner(
                error = audioError,
                onRetry = onRetryAudio,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = if (tablet) 58.dp else 52.dp
                    )
            )
        }
    }
}

@Composable
private fun PracticeTopBar(
    state: PracticeUiState,
    tablet: Boolean,
    onClose: () -> Unit,
    onPause: () -> Unit,
    progressLabel: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (tablet) 52.dp else 48.dp)
            .padding(horizontal = if (tablet) 4.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.testTag("practice_close")
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Exit practice"
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.chartTitle,
                style = if (tablet) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.titleSmall
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (tablet) {
                Text(
                    text = "Wait mode",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
        Spacer(Modifier.width(if (tablet) 16.dp else 8.dp))
        Text(
            text = progressLabel,
            style = if (tablet) {
                MaterialTheme.typography.titleSmall
            } else {
                MaterialTheme.typography.labelMedium
            },
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .testTag("practice_progress")
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
        IconButton(
            onClick = onPause,
            enabled = !state.paused && !state.completed,
            modifier = Modifier
                .testTag("practice_pause")
                .semantics { contentDescription = "Pause practice" }
        ) {
            PauseGlyph(modifier = Modifier.size(if (tablet) 22.dp else 20.dp))
        }
    }
}

@Composable
private fun AudioErrorBanner(
    error: AudioCaptureError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = when (error) {
        is AudioCaptureError.PermissionDenied -> "Microphone unavailable"
        is AudioCaptureError.InitializationFailed -> "Couldn't start the microphone"
        is AudioCaptureError.ReadFailed -> "Microphone stopped"
        is AudioCaptureError.RouteChanged -> "Audio input changed"
    }
    val message = when (error) {
        is AudioCaptureError.PermissionDenied -> error.message
        is AudioCaptureError.InitializationFailed -> error.message
        is AudioCaptureError.ReadFailed -> error.message
        is AudioCaptureError.RouteChanged -> error.message
    }

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 3.dp,
        shadowElevation = 5.dp,
        modifier = modifier
            .widthIn(max = 560.dp)
            .testTag("practice_audio_error")
            .semantics {
                liveRegion = LiveRegionMode.Assertive
            }
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(
                onClick = onRetry,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier.testTag("practice_audio_retry")
            ) {
                Text("Retry")
            }
        }
    }
}

@Composable
private fun PauseGlyph(modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier = modifier) {
        val barWidth = size.width * 0.24f
        val barHeight = size.height * 0.72f
        val corner = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
        drawRoundRect(
            color = color,
            topLeft = androidx.compose.ui.geometry.Offset(
                x = size.width * 0.2f,
                y = size.height * 0.14f
            ),
            size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
            cornerRadius = corner
        )
        drawRoundRect(
            color = color,
            topLeft = androidx.compose.ui.geometry.Offset(
                x = size.width * 0.56f,
                y = size.height * 0.14f
            ),
            size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
            cornerRadius = corner
        )
    }
}

@Composable
private fun PracticeStatusStrip(
    state: PracticeUiState,
    tablet: Boolean,
    expectedLabelOverride: String? = null,
    statusLabelOverride: String? = null
) {
    val statusLabel = statusLabelOverride ?: state.listeningLabel
    val statusColor = if (statusLabelOverride != null) {
        MaterialTheme.colorScheme.primary
    } else when (state.phase) {
        com.keyvee.practice.PracticePhase.LISTENING,
        com.keyvee.practice.PracticePhase.WRONG -> practiceSuccessColor()
        com.keyvee.practice.PracticePhase.FALLING -> MaterialTheme.colorScheme.primary
        com.keyvee.practice.PracticePhase.PAUSED -> practiceWarningColor()
        com.keyvee.practice.PracticePhase.COMPLETE -> practiceSuccessColor()
        com.keyvee.practice.PracticePhase.IDLE -> MaterialTheme.colorScheme.outline
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (tablet) 42.dp else 36.dp)
    ) {
        if (state.expectedMidis.size > 1) {
            // Chord labels get a second line so large text and triads do not crowd
            // the accuracy/status controls off a phone-landscape screen.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = if (tablet) 16.dp else 10.dp,
                        vertical = 4.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Expected ${state.expectedChordLabel}",
                        style = if (tablet) {
                            MaterialTheme.typography.bodyMedium
                        } else {
                            MaterialTheme.typography.bodySmall
                        },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_expected_status")
                    )
                    Text(
                        text = "${state.expectedMidis.size} notes",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.testTag("practice_expected_note_count")
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        if (tablet) 16.dp else 10.dp
                    )
                ) {
                    Text(
                        text = "First try ${state.firstTryAccuracyLabel}",
                        style = if (tablet) {
                            MaterialTheme.typography.bodyMedium
                        } else {
                            MaterialTheme.typography.bodySmall
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    if (state.repeatedNote) {
                        ReArmIndicator(compact = !tablet)
                    }
                    Spacer(Modifier.weight(1f))
                    PracticeStatusIndicator(
                        state = state,
                        statusColor = statusColor,
                        statusLabel = statusLabel,
                        tablet = tablet
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (tablet) 16.dp else 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (tablet) 16.dp else 10.dp)
            ) {
                Text(
                    text = "Expected ${expectedLabelOverride ?: state.expectedNoteName}",
                    style = if (tablet) {
                        MaterialTheme.typography.bodyMedium
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("practice_expected_status")
                )
                Text(
                    text = "First try ${state.firstTryAccuracyLabel}",
                    style = if (tablet) {
                        MaterialTheme.typography.bodyMedium
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                if (state.repeatedNote) {
                    ReArmIndicator(compact = !tablet)
                }
                PracticeStatusIndicator(
                    state = state,
                    statusColor = statusColor,
                    statusLabel = statusLabel,
                    tablet = tablet
                )
            }
        }
    }
}

@Composable
private fun PracticeStatusIndicator(
    state: PracticeUiState,
    statusColor: Color,
    statusLabel: String,
    tablet: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "Practice status: $statusLabel"
            liveRegion = LiveRegionMode.Polite
        }
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(statusColor, CircleShape)
        )
        Text(
            text = statusLabel,
            style = if (tablet) {
                MaterialTheme.typography.bodyMedium
            } else {
                MaterialTheme.typography.bodySmall
            },
            maxLines = 1
        )
    }
}

@Composable
private fun ReArmIndicator(compact: Boolean) {
    Surface(
        shape = CircleShape,
        color = practiceWarningContainerColor(),
        contentColor = practiceWarningColor()
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 9.dp,
                vertical = 3.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                modifier = Modifier.size(if (compact) 13.dp else 15.dp)
            )
            Text(
                text = "Re-arm",
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FeedbackOverlay(
    state: PracticeUiState,
    wrongHint: String?,
    showNoDetectionHint: Boolean,
    showSuccessLabel: Boolean,
    modifier: Modifier = Modifier,
    successExpectedMidis: List<Int> = emptyList()
) {
    val successSetLabel = successExpectedMidis
        .distinct()
        .sorted()
        .joinToString(" + ") { midiToNoteName(it) }
    val message = when {
        wrongHint != null -> FeedbackMessage(
            text = wrongHint,
            icon = Icons.Filled.Warning,
            containerColor = practiceWarningContainerColor(),
            contentColor = practiceWarningColor(),
            tag = "practice_feedback_wrong"
        )
        showSuccessLabel -> FeedbackMessage(
            text = if (successExpectedMidis.size > 1) {
                "Correct \u2014 $successSetLabel"
            } else {
                "Correct"
            },
            icon = Icons.Filled.CheckCircle,
            containerColor = practiceSuccessContainerColor(),
            contentColor = practiceSuccessColor(),
            tag = "practice_feedback_success"
        )
        showNoDetectionHint -> FeedbackMessage(
            text = "Play " + if (state.expectedMidis.size > 1) {
                state.expectedChordLabel
            } else {
                state.expectedNoteName
            },
            icon = Icons.Filled.Info,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tag = "practice_feedback_none"
        )
        else -> null
    } ?: return

    Surface(
        color = message.containerColor,
        contentColor = message.contentColor,
        shape = CircleShape,
        tonalElevation = 2.dp,
        shadowElevation = 3.dp,
        modifier = modifier
            .widthIn(max = 460.dp)
            .testTag(message.tag)
            .semantics {
                liveRegion = LiveRegionMode.Assertive
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = message.icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message.text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun DebugInputBar(
    state: PracticeUiState,
    actions: PracticeActions,
    compact: Boolean
) {
    val enabled = !state.paused && !state.completed
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 38.dp else 44.dp)
            .padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "DEBUG",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.weight(1f))
        DebugTextButton(
            text = "Correct",
            tag = "practice_fake_correct",
            enabled = enabled,
            onClick = actions.onCorrect
        )
        DebugTextButton(
            text = "Wrong",
            tag = "practice_fake_wrong",
            enabled = enabled,
            onClick = actions.onWrong
        )
        DebugTextButton(
            text = "None",
            tag = "practice_fake_none",
            enabled = enabled,
            onClick = actions.onNone
        )
    }
}

@Composable
private fun DebugTextButton(
    text: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.testTag(tag)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun PauseOverlay(
    state: PracticeUiState,
    actions: PracticeActions,
    onSettings: () -> Unit,
    tablet: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .testTag("practice_pause_overlay")
            .semantics { contentDescription = "Pause menu" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { } }
        )
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 10.dp,
            modifier = Modifier
                .padding(if (tablet) 24.dp else 14.dp)
                .widthIn(max = 650.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(if (tablet) 24.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (tablet) 14.dp else 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (tablet) 46.dp else 38.dp)
                                .padding(if (tablet) 13.dp else 10.dp)
                        ) {
                            PauseGlyph(modifier = Modifier.fillMaxSize())
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Paused",
                            style = if (tablet) {
                                MaterialTheme.typography.headlineSmall
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("practice_pause_title")
                        )
                        Text(
                            text = "Waiting for " + if (state.expectedMidis.size > 1) {
                                state.expectedChordLabel
                            } else {
                                state.expectedNoteName
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = actions.onResume,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_resume")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Resume")
                    }
                    FilledTonalButton(
                        onClick = actions.onRestart,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_restart")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Restart")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    TextButton(
                        onClick = actions.onSkip,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_skip")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Skip")
                    }
                    TextButton(
                        onClick = onSettings,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_settings")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Settings")
                    }
                    TextButton(
                        onClick = actions.onQuit,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_quit")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Quit")
                    }
                }
            }
        }
    }
}

@Composable
private fun CompletionOverlay(
    state: PracticeUiState,
    onReplay: () -> Unit,
    onExit: () -> Unit,
    tablet: Boolean
) {
    val hasChordSteps = remember(state.notes) {
        state.notes.any { it.expectedMidis.size > 1 }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.58f))
            .testTag("practice_completion_overlay")
            .semantics { contentDescription = "Practice complete" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { } }
        )
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 10.dp,
            modifier = Modifier
                .padding(if (tablet) 24.dp else 14.dp)
                .widthIn(max = 620.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(if (tablet) 24.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (tablet) 16.dp else 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = practiceSuccessColor(),
                        modifier = Modifier.size(if (tablet) 48.dp else 38.dp)
                    )
                    Column {
                        Text(
                            text = "Song complete",
                            style = if (tablet) {
                                MaterialTheme.typography.headlineSmall
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "You reached ${state.notes.lastOrNull()?.let { midiToNoteName(it.midi) } ?: "the end"}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SummaryMetric(
                        label = "First-try accuracy",
                        value = state.firstTryAccuracyLabel,
                        modifier = Modifier.weight(1f),
                        tablet = tablet
                    )
                    SummaryMetric(
                        label = "Wrong attempts",
                        value = state.wrongAttempts.toString(),
                        modifier = Modifier.weight(1f),
                        tablet = tablet
                    )
                }

                if (hasChordSteps) {
                    SummaryMetric(
                        label = "Chord-tone recall",
                        value = state.chordToneRecallLabel,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("practice_completion_chord_recall"),
                        tablet = tablet
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onReplay,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_replay")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Replay")
                    }
                    FilledTonalButton(
                        onClick = onExit,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("practice_exit")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Exit")
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    tablet: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (tablet) 16.dp else 12.dp,
                vertical = if (tablet) 12.dp else 8.dp
            )
        ) {
            Text(
                text = value,
                style = if (tablet) {
                    MaterialTheme.typography.headlineMedium
                } else {
                    MaterialTheme.typography.headlineSmall
                },
                fontWeight = FontWeight.Bold
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun demoPreviewState(stepIndex: Int, wrongAttempts: Int = 0): PracticeUiState {
    val chart = DemoPracticeChart.create()
    return buildPracticeUiState(
        chart = chart,
        snapshot = com.keyvee.practice.PracticeSnapshot(
            phase = com.keyvee.practice.PracticePhase.LISTENING,
            stepIndex = stepIndex,
            totalSteps = chart.notes.size,
            expectedMidis = chart.notes[stepIndex].expectedMidis,
            firstTryCorrect = stepIndex,
            wrongAttempts = wrongAttempts
        )
    )
}

@Preview(name = "Practice phone landscape", widthDp = 760, heightDp = 360, showBackground = true)
@Composable
private fun PracticePhonePreview() {
    PianoCoachTheme(dynamicColor = false) {
        PracticeScreenContent(
            state = demoPreviewState(stepIndex = 8, wrongAttempts = 1),
            actions = PracticeActions(),
            showDebugControls = true
        )
    }
}

@Preview(name = "Practice tablet landscape", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun PracticeTabletPreview() {
    PianoCoachTheme(dynamicColor = false) {
        PracticeScreenContent(
            state = demoPreviewState(stepIndex = 4),
            actions = PracticeActions(),
            showDebugControls = true
        )
    }
}
