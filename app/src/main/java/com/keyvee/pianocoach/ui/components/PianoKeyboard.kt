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
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.dp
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
    modifier: Modifier = Modifier
) {
    val keyVisuals = remember(window) { window.keyVisuals() }
    val colors = MaterialTheme.colorScheme
    val successColor = practiceSuccessColor()
    val wrongColor = practiceWarningColor()
    val expectedOutline = colors.primary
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

    val whiteKeyColor = Color(0xFFF7F3E8)
    val whiteKeyBorder = Color(0xFF9E9B91)
    val blackKeyColor = Color(0xFF1D201F)
    val blackKeyBorder = Color(0xFF050606)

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
            val blackHeight = size.height * 0.62f
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            fun keyTop(midi: Int): Float = 0f
            fun keyHeight(midi: Int): Float =
                if (PianoLayout.isBlackKey(midi)) blackHeight else size.height

            fun drawKeyHighlight(visual: KeyVisual) {
                val top = keyTop(visual.midi)
                val height = keyHeight(visual.midi)
                val topLeft = Offset(
                    x = size.width * visual.leftFraction + borderWidth,
                    y = top + borderWidth
                )
                val highlightSize = Size(
                    width = (size.width * visual.widthFraction - borderWidth * 2f).coerceAtLeast(0f),
                    height = (height - borderWidth * 2f).coerceAtLeast(0f)
                )
                val isExpected = visual.midi in expectedMidis
                if (isExpected) {
                    drawRoundRect(
                        color = if (wrongFeedbackActive) {
                            wrongColor.copy(alpha = wrongPulse)
                        } else {
                            colors.primaryContainer.copy(alpha = 0.92f)
                        },
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        color = if (wrongFeedbackActive) wrongColor else expectedOutline,
                        topLeft = topLeft,
                        size = highlightSize,
                        cornerRadius = corner,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = if (wrongFeedbackActive) wrongColor else expectedOutline,
                        radius = 3.dp.toPx(),
                        center = Offset(
                            x = topLeft.x + highlightSize.width / 2f,
                            y = top + height - 9.dp.toPx()
                        )
                    )
                }
                if (visual.midi == successMidi && successAlpha > 0f) {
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
                val topLeft = Offset(size.width * visual.leftFraction, 0f)
                val keySize = Size(size.width * visual.widthFraction, size.height)
                drawRect(
                    color = whiteKeyColor,
                    topLeft = topLeft,
                    size = keySize
                )
                drawKeyHighlight(visual)
                drawRect(
                    color = whiteKeyBorder,
                    topLeft = topLeft,
                    size = keySize,
                    style = Stroke(width = borderWidth)
                )
            }

            keyVisuals.filter { it.isBlack }.forEach { visual ->
                val topLeft = Offset(
                    size.width * visual.leftFraction,
                    0f
                )
                val keySize = Size(size.width * visual.widthFraction, blackHeight)
                drawRoundRect(
                    color = blackKeyColor,
                    topLeft = topLeft,
                    size = keySize,
                    cornerRadius = corner
                )
                drawKeyHighlight(visual)
                drawRoundRect(
                    color = blackKeyBorder,
                    topLeft = topLeft,
                    size = keySize,
                    cornerRadius = corner,
                    style = Stroke(width = borderWidth)
                )
            }

            drawLine(
                color = colors.outlineVariant.copy(alpha = 0.85f),
                start = Offset(0f, borderWidth),
                end = Offset(size.width, borderWidth),
                strokeWidth = borderWidth
            )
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
                    if (visual.midi == successMidi) append(", correct")
                }
                Box(
                    modifier = Modifier
                        .offset(x = keyboardWidth * visual.leftFraction)
                        .width(keyboardWidth * visual.widthFraction)
                        .height(keyHeight)
                        .testTag("practice_key_${visual.midi}")
                        .semantics {
                            contentDescription = description
                        }
                )
            }
    }
}
