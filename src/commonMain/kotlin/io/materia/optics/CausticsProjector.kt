package io.materia.optics

import io.materia.core.math.Color
import io.materia.core.math.Vector2
import io.materia.core.math.Vector3
import io.materia.renderer.TextureFilter
import io.materia.renderer.TextureFormat
import io.materia.renderer.TextureWrap
import io.materia.texture.Texture2D
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Optical body kinds supported by [CausticsProjector] for real-time rainbow caustics.
 */
enum class CausticBodyKind {
    PRISM,
    CONVEX_LENS,
    FACETED_CRYSTAL
}

/**
 * An optical object placed on a studio tabletop or shallow water surface that casts
 * real-time dispersed spectral caustics.
 */
data class CausticBody(
    val id: String,
    val kind: CausticBodyKind,
    var positionX: Float,
    var positionZ: Float,
    var rotationY: Float = 0f,
    var scale: Float = 1f,
    val medium: OpticalMedium = OpticalMedium.FLINT_GLASS
)

/**
 * Surface aesthetic & physical mode for the caustics receiver plane.
 */
enum class CausticsSurfaceMode {
    STUDIO_TABLE,
    SHALLOW_WATER
}

/**
 * Real-time spectral caustics projector that computes refracted, chromatically dispersed
 * caustic patterns from a directional sun or spotlight through multiple [CausticBody] instances
 * onto a studio tabletop or shallow water surface, writing directly into a reusable [Texture2D].
 */
class CausticsProjector(
    val width: Int = 192,
    val height: Int = 192,
    val worldExtent: Float = 8f
) {
    private val accumR = FloatArray(width * height)
    private val accumG = FloatArray(width * height)
    private val accumB = FloatArray(width * height)
    private val shadowMask = FloatArray(width * height)
    private val rgbaBytes = ByteArray(width * height * 4)

    val texture: Texture2D = Texture2D(
        width = width,
        height = height,
        format = TextureFormat.RGBA8,
        wrapS = TextureWrap.CLAMP_TO_EDGE,
        wrapT = TextureWrap.CLAMP_TO_EDGE,
        magFilter = TextureFilter.LINEAR,
        minFilter = TextureFilter.LINEAR,
        textureName = "CausticsFieldTexture"
    )

    /**
     * Recomputes the caustic map for the current [bodies], [lightDirection] (pointing FROM surface TOWARD light),
     * [surfaceMode], and [timeSeconds], updating [texture] in place.
     */
    fun update(
        bodies: List<CausticBody>,
        lightDirection: Vector3,
        surfaceMode: CausticsSurfaceMode = CausticsSurfaceMode.STUDIO_TABLE,
        timeSeconds: Float = 0f,
        causticIntensity: Float = 1.0f
    ): Texture2D {
        accumR.fill(0f)
        accumG.fill(0f)
        accumB.fill(0f)
        shadowMask.fill(1f)

        val lDir = lightDirection.clone().normalize()
        val elev = lDir.y.coerceIn(0.18f, 0.98f)
        // Shadow / caustic horizontal shift per unit height
        val shiftX = -lDir.x / elev
        val shiftZ = -lDir.z / elev

        val halfExtent = worldExtent * 0.5f

        // Deposit spectral photons from each optical body
        for (body in bodies) {
            depositBodyCaustics(body, shiftX, shiftZ, lDir, halfExtent, causticIntensity)
        }

        // Compose final bright studio table or shallow water surface + additive rainbow caustics
        val invW = 1f / max(1, width - 1)
        val invH = 1f / max(1, height - 1)
        var byteIdx = 0

        for (py in 0 until height) {
            val v = py * invH
            val wz = (v - 0.5f) * worldExtent
            for (px in 0 until width) {
                val u = px * invW
                val wx = (u - 0.5f) * worldExtent
                val cell = py * width + px

                // Subtle radial studio vignette so the tabletop feels bright, warm, and dimensional
                val distSq = (wx * wx + wz * wz) / (halfExtent * halfExtent)
                val studioFalloff = (1f - 0.14f * distSq).coerceIn(0.74f, 1.04f)
                val lightGrad = (0.94f + 0.08f * (wx * lDir.x + wz * lDir.z) / halfExtent).coerceIn(0.84f, 1.08f)

                var baseR: Float
                var baseG: Float
                var baseB: Float

                if (surfaceMode == CausticsSurfaceMode.STUDIO_TABLE) {
                    // Clean warm sunlit travertine / architectural studio tabletop with faint grid grain
                    val grain = 0.008f * sin(wx * 9.3f + wz * 4.1f) * cos(wz * 7.7f)
                    baseR = (0.945f + grain) * studioFalloff * lightGrad
                    baseG = (0.928f + grain) * studioFalloff * lightGrad
                    baseB = (0.896f + grain) * studioFalloff * lightGrad
                } else {
                    // Bright sunlit shallow pool / turquoise-alabaster water bed with animated ripple caustics
                    val wave1 = sin(wx * 3.1f + timeSeconds * 1.8f + cos(wz * 2.4f - timeSeconds * 1.2f))
                    val wave2 = cos(wz * 3.7f - timeSeconds * 1.5f + sin(wx * 2.9f + timeSeconds * 0.9f))
                    val rippleFocus = max(0f, (wave1 + wave2) * 0.5f)
                    val waterCaustic = rippleFocus * rippleFocus * rippleFocus * 0.24f
                    baseR = (0.74f + waterCaustic * 0.95f) * studioFalloff * lightGrad
                    baseG = (0.88f + waterCaustic * 1.05f) * studioFalloff * lightGrad
                    baseB = (0.93f + waterCaustic * 1.15f) * studioFalloff * lightGrad
                }

                // Apply soft refractive body occlusion (glass casts luminous soft shadow, not black)
                val sh = shadowMask[cell]
                val r = (baseR * sh + accumR[cell]).coerceIn(0f, 1f)
                val g = (baseG * sh + accumG[cell]).coerceIn(0f, 1f)
                val b = (baseB * sh + accumB[cell]).coerceIn(0f, 1f)

                rgbaBytes[byteIdx++] = (r * 255f).toInt().coerceIn(0, 255).toByte()
                rgbaBytes[byteIdx++] = (g * 255f).toInt().coerceIn(0, 255).toByte()
                rgbaBytes[byteIdx++] = (b * 255f).toInt().coerceIn(0, 255).toByte()
                rgbaBytes[byteIdx++] = 255.toByte()
            }
        }

        texture.setData(rgbaBytes)
        texture.needsUpdate = true
        return texture
    }

    /**
     * Reads the accumulated caustic RGB energy at a world-space point (x, z). Useful for tests & HUD readouts.
     */
    fun sampleCausticEnergy(worldX: Float, worldZ: Float): Color {
        val u = ((worldX / worldExtent) + 0.5f).coerceIn(0f, 0.999f)
        val v = ((worldZ / worldExtent) + 0.5f).coerceIn(0f, 0.999f)
        val px = (u * (width - 1)).toInt()
        val py = (v * (height - 1)).toInt()
        val idx = py * width + px
        return Color(accumR[idx], accumG[idx], accumB[idx])
    }

    private fun depositBodyCaustics(
        body: CausticBody,
        shiftX: Float,
        shiftZ: Float,
        lightDir: Vector3,
        halfExtent: Float,
        intensity: Float
    ) {
        val radius = 0.55f * body.scale
        val cosR = cos(body.rotationY)
        val sinR = sin(body.rotationY)

        // Soft translucent footprint shadow shifted slightly by light angle
        val shadowCenterX = body.positionX + shiftX * 0.25f * body.scale
        val shadowCenterZ = body.positionZ + shiftZ * 0.25f * body.scale
        applySoftShadow(shadowCenterX, shadowCenterZ, radius * 0.95f, 0.22f, halfExtent)

        // 5-band spectral fan for smooth rainbow dispersion
        val wavelengths = OpticalMedium.SPECTRAL_WAVELENGTHS_NM
        val bandColors = Array(wavelengths.size) { OpticalMath.wavelengthToColor(wavelengths[it]) }

        when (body.kind) {
            CausticBodyKind.PRISM -> {
                // Dispersive triangular prism throws a vivid fanning rainbow ribbon perpendicular to its axis
                val axisX = cosR
                val axisZ = sinR
                val perpX = -sinR
                val perpZ = cosR
                val lightDotPerp = lightDir.x * perpX + lightDir.z * perpZ
                val dirSign = if (lightDotPerp >= 0f) -1f else 1f

                val samplesAlongEdge = 16
                for (s in 0 until samplesAlongEdge) {
                    val t = (s.toFloat() / (samplesAlongEdge - 1) - 0.5f) * 1.45f * body.scale
                    val entryX = body.positionX + axisX * t
                    val entryZ = body.positionZ + axisZ * t

                    for (wIdx in wavelengths.indices) {
                        val n = body.medium.refractiveIndex(wavelengths[wIdx])
                        val deviation = (n - 1.0f) * 1.35f * body.scale
                        val spread = (wIdx - 2) * 0.16f * body.scale
                        val hitX = entryX + shiftX * 0.65f * body.scale + perpX * dirSign * (deviation + spread)
                        val hitZ = entryZ + shiftZ * 0.65f * body.scale + perpZ * dirSign * (deviation + spread)
                        val col = bandColors[wIdx]
                        splatGaussian(
                            hitX, hitZ,
                            col.r * 0.28f * intensity,
                            col.g * 0.28f * intensity,
                            col.b * 0.28f * intensity,
                            sigma = 0.15f * body.scale,
                            halfExtent = halfExtent
                        )
                    }
                }
            }

            CausticBodyKind.CONVEX_LENS -> {
                // Biconvex lens converges light to a bright hot focal core ringed by chromatic aberration
                val focalBaseX = body.positionX + shiftX * 0.72f * body.scale
                val focalBaseZ = body.positionZ + shiftZ * 0.72f * body.scale

                // Central white-hot caustic focus
                splatGaussian(
                    focalBaseX, focalBaseZ,
                    0.95f * intensity, 0.92f * intensity, 0.86f * intensity,
                    sigma = 0.19f * body.scale,
                    halfExtent = halfExtent
                )

                // Dispersed chromatic rings around the focal point
                val ringSteps = 18
                for (wIdx in wavelengths.indices) {
                    val n = body.medium.refractiveIndex(wavelengths[wIdx])
                    val ringRadius = (0.24f + (n - 1.50f) * 2.2f) * body.scale
                    val col = bandColors[wIdx]
                    for (k in 0 until ringSteps) {
                        val a = (k.toFloat() / ringSteps) * (2f * PI.toFloat()) + body.rotationY
                        val hx = focalBaseX + cos(a) * ringRadius
                        val hz = focalBaseZ + sin(a) * ringRadius
                        splatGaussian(
                            hx, hz,
                            col.r * 0.19f * intensity,
                            col.g * 0.19f * intensity,
                            col.b * 0.19f * intensity,
                            sigma = 0.14f * body.scale,
                            halfExtent = halfExtent
                        )
                    }
                }
            }

            CausticBodyKind.FACETED_CRYSTAL -> {
                // Faceted stone throws crisp star-like spectral caustic petals around the crystal
                val facets = 8
                for (f in 0 until facets) {
                    val angle = body.rotationY + (f.toFloat() / facets) * (2f * PI.toFloat())
                    val fx = cos(angle)
                    val fz = sin(angle)
                    val align = max(0.25f, 0.65f - 0.45f * (fx * lightDir.x + fz * lightDir.z))

                    for (wIdx in wavelengths.indices) {
                        val n = body.medium.refractiveIndex(wavelengths[wIdx])
                        val radialDist = (0.58f + (n - 1.48f) * 1.9f + (wIdx - 2) * 0.08f) * body.scale
                        val hx = body.positionX + shiftX * 0.55f * body.scale + fx * radialDist
                        val hz = body.positionZ + shiftZ * 0.55f * body.scale + fz * radialDist
                        val col = bandColors[wIdx]
                        splatGaussian(
                            hx, hz,
                            col.r * 0.34f * align * intensity,
                            col.g * 0.34f * align * intensity,
                            col.b * 0.34f * align * intensity,
                            sigma = 0.13f * body.scale,
                            halfExtent = halfExtent
                        )
                    }
                }
            }
        }
    }

    private fun applySoftShadow(cx: Float, cz: Float, radius: Float, strength: Float, halfExtent: Float) {
        val minPx = (((cx - radius * 1.5f) / worldExtent + 0.5f) * width).toInt().coerceIn(0, width - 1)
        val maxPx = (((cx + radius * 1.5f) / worldExtent + 0.5f) * width).toInt().coerceIn(0, width - 1)
        val minPy = (((cz - radius * 1.5f) / worldExtent + 0.5f) * height).toInt().coerceIn(0, height - 1)
        val maxPy = (((cz + radius * 1.5f) / worldExtent + 0.5f) * height).toInt().coerceIn(0, height - 1)
        val invTwoSigmaSq = 1f / max(0.01f, 2f * radius * radius * 0.5f)

        for (py in minPy..maxPy) {
            val wz = (py.toFloat() / max(1, height - 1) - 0.5f) * worldExtent
            val dz = wz - cz
            for (px in minPx..maxPx) {
                val wx = (px.toFloat() / max(1, width - 1) - 0.5f) * worldExtent
                val dx = wx - cx
                val atten = exp(-(dx * dx + dz * dz) * invTwoSigmaSq)
                val idx = py * width + px
                shadowMask[idx] = min(shadowMask[idx], 1f - strength * atten)
            }
        }
    }

    private fun splatGaussian(
        cx: Float,
        cz: Float,
        r: Float,
        g: Float,
        b: Float,
        sigma: Float,
        halfExtent: Float
    ) {
        if (abs(cx) > halfExtent + sigma * 2f || abs(cz) > halfExtent + sigma * 2f) return
        val reach = sigma * 2.4f
        val minPx = (((cx - reach) / worldExtent + 0.5f) * width).toInt().coerceIn(0, width - 1)
        val maxPx = (((cx + reach) / worldExtent + 0.5f) * width).toInt().coerceIn(0, width - 1)
        val minPy = (((cz - reach) / worldExtent + 0.5f) * height).toInt().coerceIn(0, height - 1)
        val maxPy = (((cz + reach) / worldExtent + 0.5f) * height).toInt().coerceIn(0, height - 1)
        val invTwoSigmaSq = 1f / max(0.0005f, 2f * sigma * sigma)

        for (py in minPy..maxPy) {
            val wz = (py.toFloat() / max(1, height - 1) - 0.5f) * worldExtent
            val dz = wz - cz
            val dz2 = dz * dz
            for (px in minPx..maxPx) {
                val wx = (px.toFloat() / max(1, width - 1) - 0.5f) * worldExtent
                val dx = wx - cx
                val w = exp(-(dx * dx + dz2) * invTwoSigmaSq)
                val idx = py * width + px
                accumR[idx] += r * w
                accumG[idx] += g * w
                accumB[idx] += b * w
            }
        }
    }
}
