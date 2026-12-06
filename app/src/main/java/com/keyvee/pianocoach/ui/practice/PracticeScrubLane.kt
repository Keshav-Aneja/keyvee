package com.keyvee.pianocoach.ui.practice

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.keyvee.pianocoach.ui.components.KeyVisual
import com.keyvee.pianocoach.ui.components.PracticeOnNote
import com.keyvee.pianocoach.ui.components.PianoWindow
import com.keyvee.pianocoach.ui.components.keyVisuals
import com.keyvee.pianocoach.ui.components.practiceNoteColor
import kotlin.math.roundToInt

@Composable
internal fun PracticeLaneScrubHost(
    state: PracticeUiState,
    scrubState: PracticeScrubUiState,
    window: PianoWindow,
    fallProgress: Float,
    successMidi: Int?,
    successMidis: Set<Int>,
    successAlpha: Float,
    compact: Boolean,
    showNoteNames: Boolean,
    onScrubStart: () -> Unit,
    onScrubTargetChange: (Int) -> Unit,
    onScrubCommit: () -> Unit,
    onScrubCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val notes = state.notes
    val lastIndex = notes.lastIndex.coerceAtLeast(0)
    val currentStep by rememberUpdatedState(state.currentChartIndex.coerceIn(0, lastIndex))
    val currentScrub by rememberUpdatedState(scrubState)
    val startScrub by rememberUpdatedState(onScrubStart)
    val changeTarget by rememberUpdatedState(onScrubTargetChange)
    val commitScrub by rememberUpdatedState(onScrubCommit)
    val cancelScrub by rememberUpdatedState(onScrubCancel)

    var localActive by remember { mutableStateOf(scrubState.active) }
    var dragging by remember { mutableStateOf(false) }
    var targetValue by remember {
        mutableFloatStateOf(
            (if (scrubState.active) scrubState.targetIndex else state.currentChartIndex)
                .coerceIn(0, lastIndex)
                .toFloat()
        )
    }
    var lastDispatchedTarget by remember { mutableStateOf(targetValue.roundToInt()) }

    LaunchedEffect(scrubState.active, scrubState.targetIndex) {
        localActive = scrubState.active
        if (!dragging) {
            targetValue = scrubState.targetIndex.coerceIn(0, lastIndex).toFloat()
            lastDispatchedTarget = targetValue.roundToInt()
        }
    }

    val active = localActive || scrubState.active
    val rowHeightDp = if (compact) 54.dp else 62.dp
    val rowHeightPx = with(density) { rowHeightDp.toPx() }

    LaunchedEffect(targetValue.roundToInt(), active) {
        if (active) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun dispatchTarget(integerTarget: Int) {
        val clamped = integerTarget.coerceIn(0, lastIndex)
        if (clamped == lastDispatchedTarget) return
        lastDispatchedTarget = clamped
        changeTarget(clamped)
    }

    val dragState = rememberDraggableState { delta ->
        if (!localActive && !currentScrub.active) return@rememberDraggableState
        targetValue = (targetValue - delta / rowHeightPx).coerceIn(0f, lastIndex.toFloat())
        dispatchTarget(targetValue.roundToInt())
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = {
                    if (!currentScrub.active) {
                        localActive = true
                        dragging = true
                        targetValue = currentStep.toFloat()
                        lastDispatchedTarget = currentStep
                        startScrub()
                    } else {
                        localActive = true
                        dragging = true
                        targetValue = currentScrub.targetIndex.toFloat()
                        lastDispatchedTarget = currentScrub.targetIndex
                    }
                },
                onDragStopped = { velocity ->
                    if (!dragging) return@draggable
                    val projected = (
                        targetValue - velocity / rowHeightPx * SCRUB_FLING_SECONDS
                        ).roundToInt().coerceIn(0, lastIndex)
                    changeTarget(projected)
                    animate(
                        initialValue = targetValue,
                        targetValue = projected.toFloat(),
                        animationSpec = tween(
                            durationMillis = 180,
                            easing = FastOutSlowInEasing
                        )
                    ) { value, _ ->
                        targetValue = value
                    }
                    lastDispatchedTarget = projected
                    targetValue = projected.toFloat()
                    dragging = false
                    localActive = false
                    commitScrub()
                }
            )
            .semantics {
                contentDescription =
                    "Falling notes. Swipe vertically to review earlier or later notes."
            }
            .testTag("practice_scrub_host")
    ) {
        if (active) {
            PracticeScrubLane(
                notes = notes,
                window = window,
                targetValue = targetValue,
                rowHeight = rowHeightDp,
                compact = compact,
                showNoteNames = showNoteNames,
                onPrevious = {
                    val target = (targetValue.roundToInt() - 1).coerceIn(0, lastIndex)
                    targetValue = target.toFloat()
                    lastDispatchedTarget = target
                    changeTarget(target)
                },
                onNext = {
                    val target = (targetValue.roundToInt() + 1).coerceIn(0, lastIndex)
                    targetValue = target.toFloat()
                    lastDispatchedTarget = target
                    changeTarget(target)
                },
                onPracticeHere = {
                    val target = targetValue.roundToInt().coerceIn(0, lastIndex)
                    changeTarget(target)
                    localActive = false
                    dragging = false
                    commitScrub()
                },
                onCancel = {
                    localActive = false
                    dragging = false
                    cancelScrub()
                }
            )
        } else {
            PracticeFallingLane(
                state = state,
                window = window,
                fallProgress = fallProgress,
                successMidi = successMidi,
                successAlpha = successAlpha,
                compact = compact,
                showNoteNames = showNoteNames,
                successMidis = successMidis
            )
        }
    }
}

@Composable
private fun PracticeScrubLane(
    notes: List<com.keyvee.chart.ChartNote>,
    window: PianoWindow,
    targetValue: Float,
    rowHeight: Dp,
    compact: Boolean,
    showNoteNames: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPracticeHere: () -> Unit,
    onCancel: () -> Unit
) {
    val visualsByMidi = remember(window) {
        window.keyVisuals().associateBy { it.midi }
    }
    val targetIndex = targetValue.roundToInt().coerceIn(0, notes.lastIndex.coerceAtLeast(0))
    val targetNote = notes.getOrNull(targetIndex)
    val targetMidis = targetNote
        ?.expectedMidis
        ?.ifEmpty { listOf(targetNote.midi) }
        .orEmpty()
    val targetLabel = midiListToNoteNames(targetMidis).ifBlank { "\u2014" }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.16f))
            .semantics {
                contentDescription =
                    "Note scrubber, note ${targetIndex + 1} of ${notes.size}, $targetLabel"
            }
            .testTag("practice_scrub_lane")
    ) {
        val centerY = maxHeight / 2
        val laneWidth = maxWidth
        val barShape = RoundedCornerShape(12.dp)
        val first = (targetIndex - SCRUB_ROWS).coerceAtLeast(0)
        val last = (targetIndex + SCRUB_ROWS).coerceAtMost(notes.lastIndex)
        val activeVisuals = targetMidis.mapNotNull { visualsByMidi[it] }

        for (index in first..last) {
            val note = notes[index]
            val expected = note.expectedMidis.ifEmpty { listOf(note.midi) }.distinct().sorted()
            val visuals = expected.mapNotNull { visualsByMidi[it] }
            if (visuals.isEmpty()) continue

            val deltaRows = index - targetValue
            val rowTop = centerY + rowHeight * deltaRows - rowHeight / 2
            val distance = kotlin.math.abs(deltaRows)
            val alpha = (1f - distance * 0.11f).coerceIn(0.34f, 1f)
            val isTarget = index == targetIndex
            val color = practiceNoteColor(index)

            Box(
                modifier = Modifier
                    .offset(y = rowTop)
                    .fillMaxWidth()
                    .height(rowHeight)
                    .graphicsLayer { this.alpha = alpha }
            ) {
                visuals.forEach { visual ->
                    val widthFraction = if (visual.isBlack) {
                        visual.widthFraction * 0.92f
                    } else {
                        visual.widthFraction * 0.82f
                    }
                    Box(
                        modifier = Modifier
                            .offset(
                                x = laneWidth *
                                    (visual.centerFraction - widthFraction / 2f)
                            )
                            .width(laneWidth * widthFraction)
                            .height(rowHeight)
                            .shadow(
                                elevation = if (isTarget) 7.dp else 2.dp,
                                shape = barShape,
                                clip = false,
                                ambientColor = color,
                                spotColor = color
                            )
                            .clip(barShape)
                            .background(
                                if (isTarget) color else color.copy(alpha = 0.62f)
                            )
                            .border(
                                width = if (isTarget) 2.dp else 1.dp,
                                color = if (isTarget) {
                                    Color.White.copy(alpha = 0.85f)
                                } else {
                                    Color.White.copy(alpha = 0.26f)
                                },
                                shape = barShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showNoteNames && laneWidth * widthFraction >= 30.dp) {
                            Text(
                                text = midiToNoteName(visual.midi),
                                color = PracticeOnNote,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isTarget) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(2.dp)
                .background(Color.White.copy(alpha = 0.16f))
        )

        ScrubHeader(
            targetIndex = targetIndex,
            total = notes.size,
            targetLabel = targetLabel,
            onPrevious = onPrevious,
            onNext = onNext,
            onPracticeHere = onPracticeHere,
            onCancel = onCancel,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Release to practice here",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("practice_scrub_release_hint")
            )
        }

        if (activeVisuals.isNotEmpty()) {
            // The target row is already emphasized; this invisible marker keeps
            // accessibility focused on the current target set.
            Spacer(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(1.dp)
                    .semantics {
                        contentDescription = "Target $targetLabel"
                    }
                    .testTag("practice_scrub_target_marker")
            )
        }
    }
}

@Composable
private fun ScrubHeader(
    targetIndex: Int,
    total: Int,
    targetLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPracticeHere: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Note ${targetIndex + 1} / $total",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("practice_scrub_target")
                )
                Text(
                    text = targetLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onPrevious,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 6.dp,
                    vertical = 4.dp
                ),
                modifier = Modifier.testTag("practice_scrub_previous")
            ) {
                Text("Prev")
            }
            TextButton(
                onClick = onNext,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 6.dp,
                    vertical = 4.dp
                ),
                modifier = Modifier.testTag("practice_scrub_next")
            ) {
                Text("Next")
            }
            Button(
                onClick = onPracticeHere,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 10.dp,
                    vertical = 4.dp
                ),
                modifier = Modifier.testTag("practice_scrub_commit")
            ) {
                Text("Practice", maxLines = 1)
            }
            TextButton(
                onClick = onCancel,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 6.dp,
                    vertical = 4.dp
                ),
                modifier = Modifier.testTag("practice_scrub_cancel")
            ) {
                Text("Cancel")
            }
        }
    }
}

private const val SCRUB_ROWS = 5
private const val SCRUB_FLING_SECONDS = 0.11f
