package io.materia.optics

import io.materia.core.math.Color
import io.materia.core.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Physical optical medium defined by Cauchy dispersion parameters:
 * n(lambda_um) = cauchyA + cauchyB / (lambda_um^2)
 */
data class OpticalMedium(
    val name: String,
    val ior: Float,
    val cauchyA: Float,
    val cauchyB: Float,
    val abbeNumber: Float,
    val absorption: Color = Color.WHITE,
    val isConductor: Boolean = false
) {
    /**
     * Evaluates the refractive index at [wavelengthNm] (visible range ~380..750 nm).
     */
    fun refractiveIndex(wavelengthNm: Float): Float {
        val lambdaUm = (wavelengthNm.coerceIn(360f, 780f)) / 1000f
        return (cauchyA + cauchyB / (lambdaUm * lambdaUm)).coerceAtLeast(1.0001f)
    }

    /**
     * Critical angle in radians for light exiting this medium into air (n = 1.0).
     */
    fun criticalAngleRadians(wavelengthNm: Float = 589.3f): Float {
        val n = refractiveIndex(wavelengthNm)
        if (n <= 1f) return (PI / 2.0).toFloat()
        return asin((1f / n).coerceIn(-1f, 1f))
    }

    /**
     * Critical angle in degrees for light exiting this medium into air.
     */
    fun criticalAngleDegrees(wavelengthNm: Float = 589.3f): Float =
        criticalAngleRadians(wavelengthNm) * (180f / PI.toFloat())

    companion object {
        val AIR = OpticalMedium("Air", ior = 1.0003f, cauchyA = 1.00028f, cauchyB = 0.00001f, abbeNumber = 89f)
        val WATER = OpticalMedium("Water", ior = 1.333f, cauchyA = 1.324f, cauchyB = 0.0030f, abbeNumber = 55.8f)
        val CROWN_GLASS = OpticalMedium("Crown Glass", ior = 1.52f, cauchyA = 1.5046f, cauchyB = 0.0042f, abbeNumber = 64.2f)
        val QUARTZ = OpticalMedium("Quartz", ior = 1.544f, cauchyA = 1.535f, cauchyB = 0.0033f, abbeNumber = 67.8f)
        val FLINT_GLASS = OpticalMedium("Flint Glass", ior = 1.62f, cauchyA = 1.595f, cauchyB = 0.0092f, abbeNumber = 36.4f)
        val SAPPHIRE = OpticalMedium("Sapphire", ior = 1.77f, cauchyA = 1.752f, cauchyB = 0.0064f, abbeNumber = 72.2f)
        val DIAMOND = OpticalMedium("Diamond", ior = 2.417f, cauchyA = 2.378f, cauchyB = 0.0135f, abbeNumber = 55.3f)
        val ROUGH_CRYSTAL = OpticalMedium("Rough Crystal", ior = 1.48f, cauchyA = 1.468f, cauchyB = 0.0045f, abbeNumber = 58f)
        val MERCURY = OpticalMedium("Mercury", ior = 1.62f, cauchyA = 1.62f, cauchyB = 0.0f, abbeNumber = 0f, isConductor = true)

        /** Canonical RGB / spectral sample wavelengths in nanometers. */
        val SPECTRAL_WAVELENGTHS_NM = floatArrayOf(650f, 585f, 535f, 485f, 440f)
        val RGB_WAVELENGTHS_NM = floatArrayOf(650f, 535f, 450f)
    }
}

/**
 * Named spectral bands used by optical puzzles, caustics, and dispersion visualizations.
 */
enum class SpectralBand(val wavelengthNm: Float, val displayName: String, val color: Color) {
    WHITE(550f, "White", Color(1.0f, 0.99f, 0.96f)),
    RED(650f, "Red", Color(1.0f, 0.22f, 0.16f)),
    ORANGE(605f, "Orange", Color(1.0f, 0.56f, 0.12f)),
    GREEN(535f, "Green", Color(0.18f, 0.96f, 0.36f)),
    CYAN(490f, "Cyan", Color(0.14f, 0.88f, 1.0f)),
    BLUE(450f, "Blue", Color(0.24f, 0.44f, 1.0f)),
    VIOLET(415f, "Violet", Color(0.62f, 0.24f, 1.0f))
}

/**
 * Result of applying Snell's law at an optical interface.
 */
data class RefractionResult(
    val direction: Vector3,
    val totalInternalReflection: Boolean,
    val fresnelReflectance: Float
)

/**
 * Core geometric optics calculations: Snell's law, Total Internal Reflection (TIR),
 * Fresnel reflectance, and visible wavelength-to-RGB conversion.
 */
object OpticalMath {

    /**
     * Reflects unit [incident] vector around unit [normal].
     */
    fun reflect(incident: Vector3, normal: Vector3): Vector3 {
        val d = incident.dot(normal)
        return Vector3(
            incident.x - 2f * d * normal.x,
            incident.y - 2f * d * normal.y,
            incident.z - 2f * d * normal.z
        ).normalize()
    }

    /**
     * Exact dielectric Fresnel reflectance via Schlick approximation with exact TIR handling.
     */
    fun fresnelDielectric(cosThetaI: Float, n1: Float, n2: Float): Float {
        val clampedCos = abs(cosThetaI).coerceIn(0f, 1f)
        val eta = n1 / n2
        val sin2T = eta * eta * (1f - clampedCos * clampedCos)
        if (sin2T >= 1f) return 1f
        val r0Root = (n1 - n2) / (n1 + n2)
        val r0 = r0Root * r0Root
        val cosX = if (n1 > n2) sqrt((1f - sin2T).coerceAtLeast(0f)) else clampedCos
        val oneMinus = (1f - cosX).coerceIn(0f, 1f)
        val pow5 = oneMinus * oneMinus * oneMinus * oneMinus * oneMinus
        return (r0 + (1f - r0) * pow5).coerceIn(0f, 1f)
    }

    /**
     * Computes Snell's law refraction for unit [incident] direction hitting a surface with unit [normal].
     * Automatically orients the normal against the incident ray and detects Total Internal Reflection.
     */
    fun refract(incident: Vector3, normal: Vector3, n1: Float, n2: Float): RefractionResult {
        val inc = incident.clone().normalize()
        var n = normal.clone().normalize()
        var cosI = -inc.dot(n)
        if (cosI < 0f) {
            n = Vector3(-n.x, -n.y, -n.z)
            cosI = -inc.dot(n)
        }
        val eta = n1 / n2
        val sin2T = eta * eta * (1f - cosI * cosI)
        val fresnel = fresnelDielectric(cosI, n1, n2)
        if (sin2T > 1f - 1e-6f) {
            return RefractionResult(
                direction = reflect(inc, n),
                totalInternalReflection = true,
                fresnelReflectance = 1f
            )
        }
        val cosT = sqrt((1f - sin2T).coerceAtLeast(0f))
        val k = eta * cosI - cosT
        val refracted = Vector3(
            eta * inc.x + k * n.x,
            eta * inc.y + k * n.y,
            eta * inc.z + k * n.z
        ).normalize()
        return RefractionResult(
            direction = refracted,
            totalInternalReflection = false,
            fresnelReflectance = fresnel
        )
    }

    /**
     * Converts a visible light wavelength in nanometers (380..750 nm) to a vivid linear RGB color.
     */
    fun wavelengthToColor(wavelengthNm: Float): Color {
        val wl = wavelengthNm.coerceIn(380f, 750f)
        var r = 0f
        var g = 0f
        var b = 0f
        when {
            wl < 440f -> {
                r = -(wl - 440f) / (440f - 380f)
                g = 0f
                b = 1f
            }
            wl < 490f -> {
                r = 0f
                g = (wl - 440f) / (490f - 440f)
                b = 1f
            }
            wl < 510f -> {
                r = 0f
                g = 1f
                b = -(wl - 510f) / (510f - 490f)
            }
            wl < 580f -> {
                r = (wl - 510f) / (580f - 510f)
                g = 1f
                b = 0f
            }
            wl < 645f -> {
                r = 1f
                g = -(wl - 645f) / (645f - 580f)
                b = 0f
            }
            else -> {
                r = 1f
                g = 0f
                b = 0f
            }
        }
        val factor = when {
            wl < 420f -> 0.35f + 0.65f * (wl - 380f) / (420f - 380f)
            wl > 700f -> 0.35f + 0.65f * (750f - wl) / (750f - 700f)
            else -> 1f
        }
        val gamma = 0.8f
        return Color(
            r = if (r > 0f) (r * factor).toDouble().pow(gamma.toDouble()).toFloat() else 0f,
            g = if (g > 0f) (g * factor).toDouble().pow(gamma.toDouble()).toFloat() else 0f,
            b = if (b > 0f) (b * factor).toDouble().pow(gamma.toDouble()).toFloat() else 0f
        )
    }

    /**
     * Returns the spectral angular spread (radians) between red (650nm) and blue (450nm)
     * for a ray refracted across a single interface.
     */
    fun angularDispersion(incident: Vector3, normal: Vector3, medium: OpticalMedium): Float {
        val red = refract(incident, normal, 1f, medium.refractiveIndex(650f)).direction
        val blue = refract(incident, normal, 1f, medium.refractiveIndex(450f)).direction
        val dot = red.dot(blue).coerceIn(-1f, 1f)
        return kotlin.math.acos(dot)
    }
}
