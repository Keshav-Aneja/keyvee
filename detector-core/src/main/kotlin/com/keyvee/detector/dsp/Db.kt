package com.keyvee.detector.dsp

import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow

object Db {
    const val EPS: Double = 1e-12

    fun powerToDb(power: Double): Double = 10.0 * log10(power + EPS)

    fun amplitudeToDb(amplitude: Double): Double = 20.0 * log10(amplitude + EPS)

    fun dbToPower(db: Double): Double = 10.0.pow(db / 10.0)

    fun cents(frequencyHz: Double, referenceHz: Double): Double =
        1200.0 * ln(frequencyHz / referenceHz) / ln(2.0)

    fun midiToHz(midi: Int, tuningCents: Double = 0.0): Double =
        440.0 * 2.0.pow((midi - 69) / 12.0) * 2.0.pow(tuningCents / 1200.0)

    fun hzToMidi(frequencyHz: Double): Double =
        69.0 + 12.0 * ln(frequencyHz / 440.0) / ln(2.0)
}
