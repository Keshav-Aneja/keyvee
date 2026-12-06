package com.keyvee.pianocoach.ui.practice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.keyvee.chart.ChartNote
import com.keyvee.pianocoach.ui.components.KeyVisual
import com.keyvee.pianocoach.ui.components.PracticeOnNote
import com.keyvee.pianocoach.ui.components.PianoWindow
import com.keyvee.pianocoach.ui.components.keyVisuals
import com.keyvee.pianocoach.ui.components.practiceNoteColor
import com.keyvee.pianocoach.ui.components.practiceSuccessColor

private data class LaneBar(
    val midi: Int,
    val visual: KeyVisual
)

private data class LaneRow(
    val rank: Int,
    val expectedMidis: List<Int>,
    val bars: List<LaneBar>
) {
    val isActive: Boolean get() = rank == 0
    val isChord: Boolean get() = expectedMidis.size > 1
    val chordLabel: String
        get() = expectedMidis.joinToString(" + ") { midiToNoteName(it) }
}

private fun ChartNote.laneExpectedMidis(): List<Int> =
    expectedMidis.ifEmpty { listOf(midi) }.distinct().sorted()

private fun nearText(rank: Int): String =
    "$rank note${if (rank == 1) "" else "s"} ahead"

private fun laneRowDescription(row: LaneRow, fallProgress: Float): String =
    if (row.isChord) {
        buildString {
            append(if (row.isActive) "Active chord " else "Upcoming chord ")
            append(row.chordLabel)
            if (row.isActive) {
                if (fallProgress < 1f) append(", falling")
            } else {
                append(", ")
                append(nearText(row.rank))
            }
        }
    } else {
        val noteName = midiToNoteName(row.expectedMidis.first())
        if (row.isActive) {
            buildString {
                append("Active note ")
                append(noteName)
                if (fallProgress < 1f) append(", falling")
            }
        } else {
            "Upcoming note $noteName, ${nearText(row.rank)}"
        }
}

private fun laneTag(row: LaneRow): String =
    if (row.isActive) "practice_active_note" else "practice_upcoming_note_${row.rank}"

@Composable
internal fun PracticeFallingLane(
    state: PracticeUiState,
    window: PianoWindow,
    fallProgress: Float,
    successMidi: Int?,
    successAlpha: Float,
    compact: Boolean,
    modifier: Modifier = Modifier,
    showNoteNames: Boolean = true,
    successMidis: Set<Int>? = null
) {
    val activeNote = state.currentNote ?: return
    val visualsByMidi = remember(window) {
        window.keyVisuals().associateBy { it.midi }
    }
    val activeMidis = state.expectedMidis
        .ifEmpty { activeNote.laneExpectedMidis() }
        .distinct()
        .sorted()
    val activeBars = activeMidis.mapNotNull { midi ->
        visualsByMidi[midi]?.let { LaneBar(midi, it) }
    }
    if (activeBars.isEmpty()) return
    val activeRow = LaneRow(
        rank = 0,
        expectedMidis = activeMidis,
        bars = activeBars
    )
    val upcomingLimit = if (compact) 2 else 4
    val upcoming = remember(state.currentChartIndex, state.notes, visualsByMidi, compact) {
        state.notes
            .drop(state.currentChartIndex + 1)
            .take(upcomingLimit)
            .mapNotNull { note ->
                val expected = note.laneExpectedMidis()
                val bars = expected.mapNotNull { midi ->
                    visualsByMidi[midi]?.let { LaneBar(midi, it) }
                }
                if (bars.isEmpty()) {
                    null
                } else {
                    LaneRow(
                        rank = 0,
                        expectedMidis = expected,
                        bars = bars
                    )
                }
            }
            .mapIndexed { index, row -> row.copy(rank = index + 1) }
    }
    val laneRows = listOf(activeRow) + upcoming
    val slotCount = laneRows.size
    val successColor = practiceSuccessColor()
    val barShape = RoundedCornerShape(12.dp)
    val successSet = successMidis ?: successMidi?.let { setOf(it) } ?: emptySet()
    val successLabel = successSet.sorted().joinToString(" + ") { midiToNoteName(it) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag("practice_falling_lane")
    ) {
        val gap = if (compact) 6.dp else 8.dp
        val preferredBarHeight = if (compact) 38.dp else 56.dp
        val availableForSlots = (maxHeight - gap * (slotCount - 1)).coerceAtLeast(12.dp)
        val barHeight = minOf(preferredBarHeight, availableForSlots / slotCount)
        val slot = barHeight + gap
        val baseTop = maxHeight - barHeight
        val stackShift = slot * (1f - fallProgress.coerceIn(0f, 1f)) * slotCount
        val activeTop = baseTop - stackShift
        val laneWidth = maxWidth

        fun barWidthFraction(visual: KeyVisual): Float =
            if (visual.isBlack) {
                visual.widthFraction * 0.92f
            } else {
                visual.widthFraction * 0.82f
            }

        fun barLeft(visual: KeyVisual, widthFraction: Float): Dp =
            laneWidth * (visual.centerFraction - widthFraction / 2f)

        laneRows.forEach { row ->
            val rowTop = activeTop - slot * row.rank
            val rowColor = practiceNoteColor(row.rank)
            val description = laneRowDescription(row, fallProgress)
            Box(
                modifier = Modifier
                    .offset(y = rowTop)
                    .fillMaxWidth()
                    .height(barHeight)
            ) {
                row.bars.forEach { bar ->
                    val widthFraction = barWidthFraction(bar.visual)
                    Box(
                        modifier = Modifier
                            .offset(x = barLeft(bar.visual, widthFraction))
                            .width(laneWidth * widthFraction)
                            .height(barHeight)
                            .shadow(
                                elevation = if (row.isActive) 5.dp else 3.dp,
                                shape = barShape,
                                clip = false,
                                ambientColor = rowColor,
                                spotColor = rowColor
                            )
                            .drawBehind {
                                val halo = if (row.isActive) 5.dp.toPx() else 3.dp.toPx()
                                drawRoundRect(
                                    color = rowColor.copy(
                                        alpha = if (row.isActive) 0.10f else 0.05f
                                    ),
                                    topLeft = Offset(-halo, -halo),
                                    size = Size(
                                        width = size.width + halo * 2f,
                                        height = size.height + halo * 2f
                                    ),
                                    cornerRadius = CornerRadius(12.dp.toPx() + halo)
                                )
                            }
                            .semantics { contentDescription = description }
                            .testTag(laneTag(row))
                            .clip(barShape)
                            .background(rowColor)
                            .border(
                                width = 1.dp,
                                color = Color.White.copy(
                                    alpha = if (row.isActive) 0.55f else 0.28f
                                ),
                                shape = barShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (showNoteNames && laneWidth * widthFraction >= 28.dp) {
                            Text(
                                text = midiToNoteName(bar.midi),
                                color = PracticeOnNote,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag(
                                    "practice_lane_label_${bar.midi}"
                                )
                            )
                        }
                    }
                }
            }
        }

        if (successAlpha > 0f) {
            successSet
                .sorted()
                .mapNotNull { visualsByMidi[it] }
                .forEach { successVisual ->
                    val widthFraction = barWidthFraction(successVisual)
                    Box(
                        modifier = Modifier
                            .offset(
                                x = barLeft(successVisual, widthFraction),
                                y = baseTop
                            )
                            .width(laneWidth * widthFraction)
                            .height(barHeight)
                            .graphicsLayer { alpha = successAlpha.coerceIn(0f, 1f) }
                            .shadow(
                                elevation = 4.dp,
                                shape = barShape,
                                clip = false,
                                ambientColor = successColor,
                                spotColor = successColor
                            )
                            .semantics {
                                contentDescription = if (successSet.size > 1) {
                                    "Correct chord note " +
                                        "${midiToNoteName(successVisual.midi)}, " +
                                        "complete set $successLabel"
                                } else {
                                    "Correct, ${midiToNoteName(successVisual.midi)}"
                                }
                            }
                            .testTag("practice_success_note_${successVisual.midi}")
                            .clip(barShape)
                            .background(successColor),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = 0.5f
                                    scaleY = 0.5f
                                }
                        )
                    }
                }
            }
    }
}
