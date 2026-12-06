package com.keyvee.pianocoach.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvee.pianocoach.ui.practice.midiToNoteName

internal data class PianoWindow(
    val whiteMidis: List<Int>,
    val visibleMidis: List<Int>
) {
    val firstMidi: Int get() = visibleMidis.first()
    val lastMidi: Int get() = visibleMidis.last()
}

internal data class KeyVisual(
    val midi: Int,
    val leftFraction: Float,
    val widthFraction: Float,
    val isBlack: Boolean
) {
    val centerFraction: Float get() = leftFraction + widthFraction / 2f
}

internal object PianoLayout {
    private val WHITE_PITCH_CLASSES = setOf(0, 2, 4, 5, 7, 9, 11)
    private val fullWhiteMidis = (21..108).filter(::isWhiteKey)

    fun isBlackKey(midi: Int): Boolean = midi.mod(12) !in WHITE_PITCH_CLASSES

    fun isWhiteKey(midi: Int): Boolean = !isBlackKey(midi)

    /**
     * Chooses a contiguous white-key window. Tablet layouts keep a stable window around the
     * chart range; compact layouts center the active note so it remains legible.
     */
    fun window(
        activeMidi: Int,
        chartMinMidi: Int,
        chartMaxMidi: Int,
        whiteKeyCount: Int,
        autoScroll: Boolean
    ): PianoWindow {
        require(whiteKeyCount in 7..fullWhiteMidis.size)

        val activeWhiteIndex = whiteIndexAtOrBelow(activeMidi)
        val chartMinWhite = whiteIndexAtOrBelow(chartMinMidi)
        val chartMaxWhite = whiteIndexAtOrAbove(chartMaxMidi)
        val chartWhiteSpan = (chartMaxWhite - chartMinWhite + 1).coerceAtLeast(1)

        val desiredStart = if (autoScroll || chartWhiteSpan > whiteKeyCount) {
            activeWhiteIndex - whiteKeyCount / 2
        } else {
            chartMinWhite - (whiteKeyCount - chartWhiteSpan) / 2
        }
        val start = desiredStart.coerceIn(0, fullWhiteMidis.size - whiteKeyCount)
        val whiteMidis = fullWhiteMidis.subList(start, start + whiteKeyCount).toList()
        val firstMidi = whiteMidis.first()
        val lastMidi = whiteMidis.last()
        return PianoWindow(
            whiteMidis = whiteMidis,
            visibleMidis = (firstMidi..lastMidi).toList()
        )
    }

    internal fun whiteMidiCount(): Int = fullWhiteMidis.size

    private fun whiteIndexAtOrBelow(midi: Int): Int {
        val index = fullWhiteMidis.indexOfLast { it <= midi }
        return if (index >= 0) index else 0
    }

    private fun whiteIndexAtOrAbove(midi: Int): Int {
        val index = fullWhiteMidis.indexOfFirst { it >= midi }
        return if (index >= 0) index else fullWhiteMidis.lastIndex
    }
}

internal fun PianoWindow.keyVisuals(): List<KeyVisual> {
    if (whiteMidis.isEmpty()) return emptyList()
    val whiteWidth = 1f / whiteMidis.size

    val whites = whiteMidis.mapIndexed { index, midi ->
        KeyVisual(
            midi = midi,
            leftFraction = index * whiteWidth,
            widthFraction = whiteWidth,
            isBlack = false
        )
    }
    val blackWidth = whiteWidth * 0.62f
    val blacks = visibleMidis
        .filter(PianoLayout::isBlackKey)
        .mapNotNull { midi ->
            val lowerWhiteIndex = whiteMidis.indexOfLast { it < midi }
            if (lowerWhiteIndex !in 0 until whiteMidis.lastIndex) return@mapNotNull null
            val center = (lowerWhiteIndex + 1) * whiteWidth
            KeyVisual(
                midi = midi,
                leftFraction = center - blackWidth / 2f,
                widthFraction = blackWidth,
                isBlack = true
            )
        }
    return whites + blacks
}

internal fun PianoWindow.keyVisualFor(midi: Int): KeyVisual? =
    keyVisuals().firstOrNull { it.midi == midi }

@Composable
internal fun PianoKeyboard(
    window: PianoWindow,
    expectedMidis: Set<Int>,
    successMidi: Int?,
    successAlpha: Float,
    wrongFeedbackActive: Boolean,
    modifier: Modifier = Modifier,
    showNoteNames: Boolean = true,
    successMidis: Set<Int>? = null
) {
    val keyVisuals = remember(window) { window.keyVisuals() }
    val successColor = practiceSuccessColor()
    val wrongColor = practiceWarningColor()
    val expectedOutline = PracticeGold
    val successMidisToDraw = successMidis
        ?: successMidi?.let { setOf(it) }
        ?: emptySet()
    val wrongPulse by rememberInfiniteTransition(label = "wrong-key-pulse")
        .animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 450),
                repeatMode = RepeatMode.Reverse
            ),
            label = "wrong-key-alpha"
        )

    val whiteKeyColor = PracticeKeyboardWhite
    val whiteKeyBorder = PracticeKeyboardWhiteEdge
    val blackKeyColor = PracticeKeyboardBlack

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .testTag("practice_keyboard")
            .semantics {
                contentDescription = "Piano keyboard, " +
                    "${midiToNoteName(window.firstMidi)} to ${midiToNoteName(window.lastMidi)}"
            }
    ) {
        val keyboardWidth = maxWidth
        val keyboardHeight = maxHeight

        Canvas(modifier = Modifier.fillMaxSize()) {
            val borderWidth = 1.dp.toPx()
            val whiteKeyCount = keyVisuals.count { !it.isBlack }.coerceAtLeast(1)
            val keyGap = (size.width / whiteKeyCount * 0.06f)
                .coerceIn(1.dp.toPx(), 3.dp.toPx())
            val whiteCorner = CornerRadius(10.dp.toPx(), 10.dp.toPx())
            val blackCorner = CornerRadius(8.dp.toPx(), 8.dp.toPx())
            val blackHeight = size.height * 0.64f

            fun topLeftFor(visual: KeyVisual): Offset = Offset(
                x = size.width * visual.leftFraction + keyGap / 2f,
                y = 0f
            )

            fun sizeFor(visual: KeyVisual): Size = Size(
                width = (size.width * visual.widthFraction - keyGap).coerceAtLeast(0f),
                height = if (visual.isBlack) blackHeight else size.height
            )

            fun drawKeyHighlight(visual: KeyVisual) {
                val topLeft = topLeftFor(visual)
                val highlightSize = sizeFor(visual)
                val corner = if (visual.isBlack) blackCorner else whiteCorner
                val isExpected = visual.midi in expectedMidis
                if (isExpected) {
                    val highlightColor =
                        if (wrongFeedbackActive) wrongColor else expectedOutline
                    val halo = 3.dp.toPx()
                    drawRoundRect(
                        color = highlightColor.copy(
                            alpha = if (wrongFeedbackActive) {
                                wrongPulse * 0.30f
                            } else {
                                0.22f
                            }
                        ),
                        topLeft = Offset(
                            x = (topLeft.x - halo).coerceAtLeast(0f),
                            y = (topLeft.y - halo).coerceAtLeast(0f)
                        ),
                        size = Size(
                            width = highlightSize.width + halo * 2f,
                            height = highlightSize.height + halo * 2f
                        ),
                        cornerRadius = CornerRadius(corner.x + halo, corner.y + halo)
                    )
                    drawRoundRect(
                        color = highlightColor.copy(
                            alpha = if (visual.isBlack) 0.88f else 0.55f
                        ),
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = highlightColor,
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                if (visual.midi in successMidisToDraw && successAlpha > 0f) {
                    drawRoundRect(
                        color = successColor.copy(alpha = successAlpha.coerceIn(0f, 1f)),
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = successColor.copy(alpha = successAlpha.coerceIn(0f, 1f)),
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner,
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }

            keyVisuals.filterNot { it.isBlack }.forEach { visual ->
                val topLeft = topLeftFor(visual)
                val keySize = sizeFor(visual)
                drawRoundRect(
                    color = whiteKeyColor,
                    topLeft = topLeft,
                    size = keySize,
                    cornerRadius = whiteCorner
                )
                drawRoundRect(
                    color = whiteKeyBorder,
                    topLeft = topLeft,
                    size = keySize,
                    cornerRadius = whiteCorner,
                    style = Stroke(width = borderWidth)
                )
                drawKeyHighlight(visual)
            }

            keyVisuals.filter { it.isBlack }.forEach { visual ->
                val topLeft = topLeftFor(visual)
                val keySize = sizeFor(visual)
                drawRoundRect(
                    color = blackKeyColor,
                    topLeft = topLeft,
                    size = keySize,
                    cornerRadius = blackCorner
                )
                drawKeyHighlight(visual)
            }
        }

        keyVisuals
            .sortedBy { it.isBlack }
            .forEach { visual ->
                val keyHeight = if (visual.isBlack) keyboardHeight * 0.62f else keyboardHeight
                val description = buildString {
                    append(midiToNoteName(visual.midi))
                    append(" key")
                    if (visual.isBlack) append(", black key")
                    if (visual.midi in expectedMidis) append(", expected key")
                    if (visual.midi in successMidisToDraw) append(", correct")
                }
                Box(
                    modifier = Modifier
                        .offset(x = keyboardWidth * visual.leftFraction)
                        .width(keyboardWidth * visual.widthFraction)
                        .height(keyHeight)
                        .testTag("practice_key_${visual.midi}")
                        .semantics {
                            contentDescription = description
                        },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    if (showNoteNames) {
                        Text(
                            text = midiToNoteName(visual.midi),
                            color = when {
                                visual.midi in expectedMidis ||
                                    visual.midi in successMidisToDraw ->
                                    PracticeOnNote
                                visual.isBlack -> Color.White.copy(alpha = 0.92f)
                                else -> Color(0xFF3A2A75)
                            },
                            fontSize = if (visual.isBlack) 8.sp else 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(
                                    bottom = if (visual.isBlack) 7.dp else 9.dp
                                )
                                .testTag("practice_key_label_${visual.midi}")
                        )
                    }
                }
            }
    }
}
