package com.keyvee.pianocoach.ui.practice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import com.keyvee.pianocoach.ui.components.keyVisualFor
import com.keyvee.pianocoach.ui.components.practiceNoteColor
import com.keyvee.pianocoach.ui.components.practiceSuccessColor

private data class LaneBar(
    val midi: Int,
    val note: ChartNote,
    val visual: KeyVisual,
    val rank: Int
)

@Composable
internal fun PracticeFallingLane(
    state: PracticeUiState,
    window: PianoWindow,
    fallProgress: Float,
    successMidi: Int?,
    successAlpha: Float,
    compact: Boolean,
    modifier: Modifier = Modifier
) {
    val activeNote = state.currentNote ?: return
    val activeVisual = window.keyVisualFor(activeNote.midi)
        ?: window.keyVisualFor(state.expectedMidis.firstOrNull() ?: activeNote.midi)
        ?: return
    val upcomingLimit = if (compact) 2 else 4
    val upcoming = remember(state.currentChartIndex, state.notes, window, compact) {
        state.notes
            .drop(state.currentChartIndex + 1)
            .take(upcomingLimit)
            .mapNotNull { note ->
                window.keyVisualFor(note.midi)?.let { visual ->
                    LaneBar(note.midi, note, visual, rank = 0)
                }
            }
            .mapIndexed { index, bar -> bar.copy(rank = index + 1) }
    }
    val activeBar = LaneBar(activeNote.midi, activeNote, activeVisual, rank = 0)
    val laneBars = listOf(activeBar) + upcoming
    val slotCount = laneBars.size
    val successColor = practiceSuccessColor()
    val barShape = RoundedCornerShape(12.dp)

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

        laneBars.forEach { bar ->
            val widthFraction = barWidthFraction(bar.visual)
            val top = activeTop - slot * bar.rank
            val isActive = bar.rank == 0
            val barColor = practiceNoteColor(bar.rank)
            val noteName = midiToNoteName(bar.midi)
            val description = if (isActive) {
                buildString {
                    append("Active note ")
                    append(noteName)
                    if (fallProgress < 1f) append(", falling")
                }
            } else {
                "Upcoming note $noteName, ${bar.rank} note${if (bar.rank == 1) "" else "s"} ahead"
            }

            Box(
                modifier = Modifier
                    .offset(x = barLeft(bar.visual, widthFraction), y = top)
                    .width(laneWidth * widthFraction)
                    .height(barHeight)
                    .shadow(
                        elevation = if (isActive) 5.dp else 3.dp,
                        shape = barShape,
                        clip = false,
                        ambientColor = barColor,
                        spotColor = barColor
                    )
                    .drawBehind {
                        val halo = if (isActive) 5.dp.toPx() else 3.dp.toPx()
                        drawRoundRect(
                            color = barColor.copy(alpha = if (isActive) 0.10f else 0.05f),
                            topLeft = Offset(-halo, -halo),
                            size = Size(
                                width = size.width + halo * 2f,
                                height = size.height + halo * 2f
                            ),
                            cornerRadius = CornerRadius(12.dp.toPx() + halo)
                        )
                    }
                    .semantics { contentDescription = description }
                    .testTag(if (isActive) "practice_active_note" else "practice_upcoming_note_${bar.rank}")
                    .clip(barShape)
                    .background(barColor)
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = if (isActive) 0.55f else 0.28f),
                        shape = barShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (laneWidth * widthFraction >= 28.dp) {
                    Text(
                        text = noteName,
                        color = PracticeOnNote,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )
                }
            }
        }

        val successVisual = successMidi?.let(window::keyVisualFor)
        if (successVisual != null && successAlpha > 0f) {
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
                        contentDescription = "Correct, ${midiToNoteName(successVisual.midi)}"
                    }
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
