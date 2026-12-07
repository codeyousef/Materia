package io.materia.lighting

import io.materia.core.math.Color
import io.materia.core.math.Vector3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Built-in procedural studio and real-world lighting environment presets.
 * Used by both CPU optical solvers and GPU physical/optical shaders (WebGL & WebGPU).
 */
enum class ProceduralEnvironmentPreset(
    val id: Int,
    val displayName: String,
    val backgroundColor: Color,
    val defaultLightDirection: Vector3,
    val keyLightColor: Color,
    val ambientColor: Color
) {
    /** Warm sunlit studio room with crisp mullioned window panes and bright sky bounce. */
    SUNLIT_WINDOW(
        id = 0,
        displayName = "Sunlit Window",
        backgroundColor = Color(0.91f, 0.90f, 0.87f),
        defaultLightDirection = Vector3(0.55f, 0.72f, 0.42f).normalize(),
        keyLightColor = Color(1.0f, 0.96f, 0.88f),
        ambientColor = Color(0.45f, 0.48f, 0.54f)
    ),

    /** Deep nocturnal urban avenue with vivid cyan, magenta, and amber vertical neon signs. */
    NEON_STREET(
        id = 1,
        displayName = "Neon Street",
        backgroundColor = Color(0.04f, 0.05f, 0.10f),
        defaultLightDirection = Vector3(-0.62f, 0.48f, 0.62f).normalize(),
        keyLightColor = Color(0.95f, 0.45f, 1.0f),
        ambientColor = Color(0.14f, 0.18f, 0.30f)
    ),

    /** Seamless high-key white photography light tent with dual overhead softboxes. */
    WHITE_PHOTO_TENT(
        id = 2,
        displayName = "White Photo Tent",
        backgroundColor = Color(0.96f, 0.97f, 0.98f),
        defaultLightDirection = Vector3(0.28f, 0.92f, 0.26f).normalize(),
        keyLightColor = Color(1.0f, 1.0f, 1.0f),
        ambientColor = Color(0.62f, 0.64f, 0.66f)
    ),

    /** Bright open studio tabletop with a strong directional sun disc for caustics. */
    BRIGHT_STUDIO(
        id = 3,
        displayName = "Bright Studio",
        backgroundColor = Color(0.94f, 0.93f, 0.90f),
        defaultLightDirection = Vector3(0.48f, 0.78f, 0.40f).normalize(),
        keyLightColor = Color(1.0f, 0.98f, 0.92f),
        ambientColor = Color(0.54f, 0.56f, 0.58f)
    );

    companion object {
        const val SCENE_USER_DATA_KEY = "proceduralEnvironmentPreset"

        fun fromId(id: Int): ProceduralEnvironmentPreset =
            entries.firstOrNull { it.id == id } ?: SUNLIT_WINDOW
    }
}

/**
 * Analytical procedural environment sampler matching the WebGL/WebGPU optical environment shader.
 */
object ProceduralEnvironment {

    /**
     * Evaluates the procedural HDR-like environment radiance along unit [direction].
     */
    fun sample(preset: ProceduralEnvironmentPreset, direction: Vector3): Color {
        val d = direction.clone().normalize()
        return when (preset) {
            ProceduralEnvironmentPreset.SUNLIT_WINDOW -> sampleSunlitWindow(d)
            ProceduralEnvironmentPreset.NEON_STREET -> sampleNeonStreet(d)
            ProceduralEnvironmentPreset.WHITE_PHOTO_TENT -> sampleWhitePhotoTent(d)
            ProceduralEnvironmentPreset.BRIGHT_STUDIO -> sampleBrightStudio(d)
        }
    }

    private fun sampleSunlitWindow(d: Vector3): Color {
        // Warm interior room with a large bright sunlit window on +X/+Z and blue sky above
        val skyT = (d.y * 0.5f + 0.5f).coerceIn(0f, 1f)
        var r = 0.28f + 0.42f * skyT
        var g = 0.27f + 0.45f * skyT
        var b = 0.25f + 0.52f * skyT

        // Bright mullioned window panes
        val inWindow = d.x > 0.25f && d.y > -0.15f && d.y < 0.78f && abs(d.z) < 0.55f
        if (inWindow) {
            val mullionH = abs(d.y - 0.30f) < 0.035f
            val mullionV = abs(d.z) < 0.035f
            if (!mullionH && !mullionV) {
                r += 1.45f
                g += 1.38f
                b += 1.22f
            } else {
                r *= 0.45f; g *= 0.45f; b *= 0.45f
            }
        }
        // Soft sun disc highlight
        val sunDot = max(0f, d.dot(ProceduralEnvironmentPreset.SUNLIT_WINDOW.defaultLightDirection))
        val sunGlow = sunDot.toDouble().pow(24.0).toFloat() * 1.8f
        return Color(r + sunGlow, g + sunGlow * 0.95f, b + sunGlow * 0.85f)
    }

    private fun sampleNeonStreet(d: Vector3): Color {
        val up = d.y.coerceIn(-1f, 1f)
        var r = 0.04f + 0.04f * max(0f, -up)
        var g = 0.05f + 0.05f * max(0f, -up)
        var b = 0.11f + 0.08f * max(0f, up)

        // Cyan vertical neon sign on left
        val cyanSign = max(0f, 1f - abs(d.x + 0.65f) * 3.5f) * max(0f, 1f - abs(d.y - 0.18f) * 2.2f)
        // Magenta vertical neon sign on right
        val magentaSign = max(0f, 1f - abs(d.x - 0.62f) * 3.2f) * max(0f, 1f - abs(d.y - 0.12f) * 2.0f)
        // Warm amber streetlamp overhead
        val amberGlow = max(0f, 1f - abs(d.z - 0.7f) * 2.8f) * max(0f, 1f - abs(d.y - 0.45f) * 2.8f)
        // Wet road stripe reflections below horizon
        val wetStrip = if (d.y < -0.05f) max(0f, sin(d.x * 14f) * 0.5f + 0.5f) * 0.35f else 0f

        r += magentaSign * 1.9f + amberGlow * 1.4f + wetStrip * 0.5f
        g += cyanSign * 1.55f + magentaSign * 0.2f + amberGlow * 0.85f + wetStrip * 0.35f
        b += cyanSign * 1.95f + magentaSign * 1.65f + wetStrip * 0.75f
        return Color(r, g, b)
    }

    private fun sampleWhitePhotoTent(d: Vector3): Color {
        // Seamless studio cyclorama with two bright overhead softboxes and crisp dark contrast strips
        var v = 0.72f + 0.18f * (d.y * 0.5f + 0.5f)
        val topBox = if (d.y > 0.65f && abs(d.x) < 0.6f && abs(d.z) < 0.6f) 1.05f else 0f
        val leftStrip = if (d.x < -0.65f && abs(d.y - 0.2f) < 0.35f) 0.75f else 0f
        val rightStrip = if (d.x > 0.65f && abs(d.y - 0.2f) < 0.35f) 0.65f else 0f
        // Studio dark negative-fill cards give diamond/mercury crisp graphic reflections
        val negFill = if (abs(d.x - 0.35f) < 0.11f && d.y > -0.1f && d.y < 0.55f && d.z > 0.2f) -0.58f else 0f
        v = (v + topBox + leftStrip + rightStrip + negFill).coerceAtLeast(0.08f)
        return Color(v, v * 1.005f, v * 1.015f)
    }

    private fun sampleBrightStudio(d: Vector3): Color {
        val skyT = (d.y * 0.5f + 0.5f).coerceIn(0f, 1f)
        val sunDot = max(0f, d.dot(ProceduralEnvironmentPreset.BRIGHT_STUDIO.defaultLightDirection))
        val sun = sunDot.toDouble().pow(18.0).toFloat() * 1.6f
        return Color(
            0.55f + 0.35f * skyT + sun,
            0.55f + 0.36f * skyT + sun * 0.96f,
            0.54f + 0.38f * skyT + sun * 0.88f
        )
    }
}
