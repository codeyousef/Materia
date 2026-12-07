package io.materia.audio

import kotlin.math.pow

/**
 * Musical scale presets for optical-to-acoustic crystal chime synthesis.
 */
enum class HarmonicScale(val semitoneOffsets: IntArray) {
    /** Dreamy glass-harp Lydian pentatonic (C, D, E, F#, G, A, B). */
    CRYSTAL_LYDIAN(intArrayOf(0, 2, 4, 6, 7, 9, 11, 12, 14, 16, 18, 19)),
    /** Warm major pentatonic (C, D, E, G, A). */
    MAJOR_PENTATONIC(intArrayOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21, 24)),
    /** Ethereal suspended quartal harmony. */
    QUARTAL_GLASS(intArrayOf(0, 5, 7, 10, 12, 17, 19, 22, 24))
}

/**
 * Optical event describing a facet glint, internal TIR bounce, or rainbow dispersion flare.
 */
data class OpticalGlintEvent(
    val facetId: Int,
    val intensity: Float,
    val wavelengthNm: Float = 550f,
    val bounceCount: Int = 1,
    val panX: Float = 0f
)

/**
 * A synthesized crystal chime cue ready for playback through [BrowserAudioEngine] or any audio backend.
 */
data class CrystalChimeCue(
    val fundamental: ProceduralAudioSpec,
    val overtone: ProceduralAudioSpec,
    val gain: Float,
    val pan: Float,
    val frequencyHz: Float
)

/**
 * Converts optical glint / internal bounce / rainbow flare events into lush glass-harp and
 * crystal-bell harmonic chime cues with per-facet cooldown debouncing and polyphony limiting.
 */
class HarmonicChimeSynth(
    var scale: HarmonicScale = HarmonicScale.CRYSTAL_LYDIAN,
    var baseFrequencyHz: Float = 329.63f, // E4
    var cooldownSeconds: Float = 0.24f,
    var maxVoicesPerSecond: Int = 12
) {
    private val lastTriggerByFacet = mutableMapOf<Int, Float>()
    private var recentTriggerCount = 0
    private var rateWindowStart = 0f

    /**
     * Evaluates an [OpticalGlintEvent] at [nowSeconds]. Returns a [CrystalChimeCue] if the glint
     * passes intensity, cooldown, and polyphony gates, or `null` otherwise.
     */
    fun triggerIfReady(event: OpticalGlintEvent, nowSeconds: Float): CrystalChimeCue? {
        if (event.intensity < 0.22f) return null

        val lastTime = lastTriggerByFacet[event.facetId]
        if (lastTime != null && (nowSeconds - lastTime) < cooldownSeconds) {
            return null
        }

        if (nowSeconds - rateWindowStart >= 1.0f) {
            rateWindowStart = nowSeconds
            recentTriggerCount = 0
        }
        if (recentTriggerCount >= maxVoicesPerSecond) {
            return null
        }

        lastTriggerByFacet[event.facetId] = nowSeconds
        recentTriggerCount++

        val offsets = scale.semitoneOffsets
        // Map wavelength (420..660nm) + facetId into musical scale pitch:
        // shorter violet/blue wavelengths sing higher; warmer red/amber glints sing lower.
        val spectralNorm = ((660f - event.wavelengthNm.coerceIn(420f, 660f)) / 240f).coerceIn(0f, 1f)
        val scaleIndex = ((spectralNorm * (offsets.size - 1)).toInt() + (event.facetId % 3))
            .coerceIn(0, offsets.size - 1)
        val semitones = offsets[scaleIndex]
        val fundamentalHz = baseFrequencyHz * 2.0.pow(semitones / 12.0).toFloat()

        // Glass/crystal bell inharmonic partial ratio (~2.756x) or pure octave shimmer on TIR
        val overtoneRatio = if (event.bounceCount >= 2) 2.0f else 2.756f
        val overtoneHz = (fundamentalHz * overtoneRatio).coerceAtMost(6400f)

        val clampedIntensity = event.intensity.coerceIn(0.22f, 1f)
        val duration = 0.55f + clampedIntensity * 0.95f + (event.bounceCount.coerceAtMost(4) * 0.14f)
        val gain = (0.10f + clampedIntensity * 0.22f).coerceIn(0.08f, 0.35f)

        val fundamental = ProceduralAudioSpec(
            waveform = AudioWaveform.SINE,
            startFrequencyHz = fundamentalHz,
            endFrequencyHz = fundamentalHz * 1.002f,
            durationSeconds = duration,
            attackSeconds = 0.008f,
            releaseSeconds = duration * 0.88f,
            oscillatorGain = gain,
            noiseGain = 0f,
            lowPassFrequencyHz = 4800f
        )

        val overtone = ProceduralAudioSpec(
            waveform = AudioWaveform.TRIANGLE,
            startFrequencyHz = overtoneHz,
            endFrequencyHz = overtoneHz * 0.996f,
            durationSeconds = duration * 0.55f,
            attackSeconds = 0.004f,
            releaseSeconds = duration * 0.50f,
            oscillatorGain = gain * 0.34f,
            noiseGain = 0f,
            lowPassFrequencyHz = 6200f
        )

        return CrystalChimeCue(
            fundamental = fundamental,
            overtone = overtone,
            gain = gain,
            pan = event.panX.coerceIn(-1f, 1f),
            frequencyHz = fundamentalHz
        )
    }

    fun reset() {
        lastTriggerByFacet.clear()
        recentTriggerCount = 0
        rateWindowStart = 0f
    }
}
