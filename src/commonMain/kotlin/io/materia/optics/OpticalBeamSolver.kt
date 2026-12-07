package io.materia.optics

import io.materia.core.math.Vector2
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interactive optical bench component types for [OpticalBeamSolver].
 */
enum class OpticalElementKind {
    /** Flat dielectric/silver mirror that reflects incoming beams. */
    MIRROR,
    /** Half-silvered beam splitter: reflects 50% and transmits 50%. */
    SPLITTER,
    /** Dispersive diamond/prism: splits WHITE into RED, GREEN, and BLUE refracted beams, or bends single wavelengths by IOR. */
    DISPERSIVE_DIAMOND
}

/**
 * A rotatable optical element on the puzzle bench (XZ plane).
 */
data class OpticalElement(
    val id: String,
    val kind: OpticalElementKind,
    val position: Vector2,
    var angleRad: Float,
    val halfLength: Float = 0.72f,
    val rotatable: Boolean = true
) {
    /** Unit surface normal of the element. */
    fun normal(): Vector2 = Vector2(-sin(angleRad), cos(angleRad))

    /** Unit tangent along the element face. */
    fun tangent(): Vector2 = Vector2(cos(angleRad), sin(angleRad))
}

/**
 * A wavelength-selective target receptor that locks in when struck by the required [SpectralBand].
 */
data class OpticalTarget(
    val id: String,
    val position: Vector2,
    val radius: Float = 0.42f,
    val requiredBand: SpectralBand
)

/**
 * A single solved light beam segment in the XZ plane.
 */
data class BeamSegment(
    val start: Vector2,
    val end: Vector2,
    val band: SpectralBand,
    val intensity: Float
)

/**
 * Result of solving the optical bench for a given set of elements and targets.
 */
data class OpticalBenchSolution(
    val segments: List<BeamSegment>,
    val litTargetIds: Set<String>,
    val totalTargets: Int
) {
    val lockRatio: Float
        get() = if (totalTargets == 0) 0f else litTargetIds.size.toFloat() / totalTargets.toFloat()

    val isSolved: Boolean
        get() = totalTargets > 0 && litTargetIds.size == totalTargets
}

/**
 * Exact 2D/XZ-plane geometric optics beam solver supporting mirrors, 50/50 beam splitters,
 * dispersive diamonds/prisms (chromatic splitting of WHITE into RED/GREEN/BLUE), and wavelength targets.
 */
object OpticalBeamSolver {

    private const val EPSILON = 1e-4f
    private const val MAX_RAY_LENGTH = 18f

    private data class PendingRay(
        val origin: Vector2,
        val direction: Vector2,
        val band: SpectralBand,
        val intensity: Float,
        val depth: Int
    )

    /**
     * Propagates an initial beam from [emitterOrigin] along [emitterDirection] through [elements]
     * and evaluates which [targets] receive their required spectral band.
     */
    fun solve(
        emitterOrigin: Vector2,
        emitterDirection: Vector2,
        emitterBand: SpectralBand = SpectralBand.WHITE,
        elements: List<OpticalElement>,
        targets: List<OpticalTarget>,
        maxBounces: Int = 12,
        arenaHalfExtent: Float = 7.5f
    ): OpticalBenchSolution {
        val segments = mutableListOf<BeamSegment>()
        val litTargets = mutableSetOf<String>()
        val queue = ArrayDeque<PendingRay>()

        val dirLen = sqrt(emitterDirection.x * emitterDirection.x + emitterDirection.y * emitterDirection.y)
        val normDir = if (dirLen > EPSILON) {
            Vector2(emitterDirection.x / dirLen, emitterDirection.y / dirLen)
        } else {
            Vector2(1f, 0f)
        }
        queue.add(PendingRay(emitterOrigin, normDir, emitterBand, 1f, 0))

        var processed = 0
        val maxTotalRays = 64

        while (queue.isNotEmpty() && processed < maxTotalRays) {
            val ray = queue.removeFirst()
            processed++
            if (ray.depth > maxBounces || ray.intensity < 0.08f) continue

            // Find closest hit among arena walls, optical elements, and targets
            var bestT = intersectArenaBounds(ray.origin, ray.direction, arenaHalfExtent)
            var hitElement: OpticalElement? = null
            var hitTarget: OpticalTarget? = null

            for (el in elements) {
                val t = if (el.kind == OpticalElementKind.DISPERSIVE_DIAMOND) {
                    intersectCircle(ray.origin, ray.direction, el.position, el.halfLength * 0.72f)
                } else {
                    intersectSegment(ray.origin, ray.direction, el)
                }
                if (t != null && t > 0.03f && t < bestT) {
                    bestT = t
                    hitElement = el
                    hitTarget = null
                }
            }

            for (target in targets) {
                val t = intersectCircle(ray.origin, ray.direction, target.position, target.radius)
                if (t != null && t > 0.03f && t < bestT) {
                    bestT = t
                    hitTarget = target
                    hitElement = null
                }
            }

            val hitPoint = Vector2(
                ray.origin.x + ray.direction.x * bestT,
                ray.origin.y + ray.direction.y * bestT
            )
            segments.add(BeamSegment(ray.origin, hitPoint, ray.band, ray.intensity))

            if (hitTarget != null) {
                val matches = hitTarget.requiredBand == ray.band
                if (matches) {
                    litTargets.add(hitTarget.id)
                }
                continue
            }

            val el = hitElement ?: continue
            val n = el.normal()
            val dot = ray.direction.x * n.x + ray.direction.y * n.y
            // Oriented normal facing against incoming ray
            val nx = if (dot < 0f) n.x else -n.x
            val ny = if (dot < 0f) n.y else -n.y
            val refDot = ray.direction.x * nx + ray.direction.y * ny
            val refl = normalize2D(
                ray.direction.x - 2f * refDot * nx,
                ray.direction.y - 2f * refDot * ny
            )
            val nudgedReflOrigin = Vector2(hitPoint.x + refl.x * 0.04f, hitPoint.y + refl.y * 0.04f)
            val nudgedTransOrigin = Vector2(hitPoint.x + ray.direction.x * 0.04f, hitPoint.y + ray.direction.y * 0.04f)

            when (el.kind) {
                OpticalElementKind.MIRROR -> {
                    queue.add(PendingRay(nudgedReflOrigin, refl, ray.band, ray.intensity * 0.96f, ray.depth + 1))
                }

                OpticalElementKind.SPLITTER -> {
                    // 50/50 reflected + transmitted
                    queue.add(PendingRay(nudgedReflOrigin, refl, ray.band, ray.intensity * 0.72f, ray.depth + 1))
                    queue.add(PendingRay(nudgedTransOrigin, ray.direction, ray.band, ray.intensity * 0.72f, ray.depth + 1))
                }

                OpticalElementKind.DISPERSIVE_DIAMOND -> {
                    // Deflection depends on incidence angle relative to diamond orientation + wavelength dispersion
                    val baseBend = (ray.direction.x * el.tangent().x + ray.direction.y * el.tangent().y) * 0.55f
                    val exitRadius = el.halfLength * 0.78f
                    if (ray.band == SpectralBand.WHITE) {
                        val bands = listOf(
                            SpectralBand.RED to (baseBend - 0.28f),
                            SpectralBand.GREEN to baseBend,
                            SpectralBand.BLUE to (baseBend + 0.28f)
                        )
                        for ((band, deltaAngle) in bands) {
                            val bent = rotate2D(ray.direction, deltaAngle)
                            val origin = Vector2(
                                el.position.x + bent.x * exitRadius,
                                el.position.y + bent.y * exitRadius
                            )
                            queue.add(PendingRay(origin, bent, band, ray.intensity * 0.85f, ray.depth + 1))
                        }
                    } else {
                        val chromaticOffset = when (ray.band) {
                            SpectralBand.RED -> -0.28f
                            SpectralBand.GREEN -> 0.0f
                            SpectralBand.BLUE -> 0.28f
                            else -> 0.0f
                        }
                        val bent = rotate2D(ray.direction, baseBend + chromaticOffset)
                        val origin = Vector2(
                            el.position.x + bent.x * exitRadius,
                            el.position.y + bent.y * exitRadius
                        )
                        queue.add(PendingRay(origin, bent, ray.band, ray.intensity * 0.90f, ray.depth + 1))
                    }
                }
            }
        }

        return OpticalBenchSolution(
            segments = segments,
            litTargetIds = litTargets,
            totalTargets = targets.size
        )
    }

    private fun intersectSegment(origin: Vector2, dir: Vector2, el: OpticalElement): Float? {
        val tan = el.tangent()
        val p1x = el.position.x - tan.x * el.halfLength
        val p1y = el.position.y - tan.y * el.halfLength
        val sx = tan.x * (el.halfLength * 2f)
        val sy = tan.y * (el.halfLength * 2f)

        val denom = dir.x * sy - dir.y * sx
        if (abs(denom) < 1e-6f) return null

        val qpx = p1x - origin.x
        val qpy = p1y - origin.y
        val t = (qpx * sy - qpy * sx) / denom
        val u = (qpx * dir.y - qpy * dir.x) / denom
        return if (t > 0f && u >= 0f && u <= 1f) t else null
    }

    private fun intersectCircle(origin: Vector2, dir: Vector2, center: Vector2, radius: Float): Float? {
        val ox = origin.x - center.x
        val oy = origin.y - center.y
        val b = ox * dir.x + oy * dir.y
        val c = ox * ox + oy * oy - radius * radius
        val disc = b * b - c
        if (disc < 0f) return null
        val sqrtD = sqrt(disc)
        val t1 = -b - sqrtD
        if (t1 > 0f) return t1
        val t2 = -b + sqrtD
        return if (t2 > 0f) t2 else null
    }

    private fun intersectArenaBounds(origin: Vector2, dir: Vector2, halfExtent: Float): Float {
        var tMin = MAX_RAY_LENGTH
        if (abs(dir.x) > 1e-6f) {
            val tx = ((if (dir.x > 0f) halfExtent else -halfExtent) - origin.x) / dir.x
            if (tx > 0f && tx < tMin) tMin = tx
        }
        if (abs(dir.y) > 1e-6f) {
            val ty = ((if (dir.y > 0f) halfExtent else -halfExtent) - origin.y) / dir.y
            if (ty > 0f && ty < tMin) tMin = ty
        }
        return max(0.05f, tMin)
    }

    private fun rotate2D(v: Vector2, angleRad: Float): Vector2 {
        val c = cos(angleRad)
        val s = sin(angleRad)
        return normalize2D(v.x * c - v.y * s, v.x * s + v.y * c)
    }

    private fun normalize2D(x: Float, y: Float): Vector2 {
        val len = sqrt(x * x + y * y)
        return if (len > 1e-6f) Vector2(x / len, y / len) else Vector2(1f, 0f)
    }
}
