package io.materia.optics

import io.materia.core.math.Vector3
import io.materia.geometry.BufferGeometry
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A triangle extracted from a [BufferGeometry] for geometric optics ray intersection.
 */
data class OpticalTriangle(
    val v0: Vector3,
    val v1: Vector3,
    val v2: Vector3,
    val normal: Vector3
)

/**
 * Ray-triangle hit record.
 */
data class OpticalRayHit(
    val distance: Float,
    val point: Vector3,
    val normal: Vector3,
    val triangleIndex: Int
)

/**
 * Summary of tracing a single ray through an optical crystal mesh.
 */
data class InternalRayTraceResult(
    val entered: Boolean,
    val internalBounces: Int,
    val tirBounces: Int,
    val returnedUpward: Boolean,
    val exitDirection: Vector3?,
    val exitPoint: Vector3?,
    val dispersionAngleRad: Float
)

/**
 * Aggregate optical quality metrics of a faceted crystal or gem evaluated via real ray tracing.
 * Drives the "stone wakes up" transition in Live Gem Cutter and facet glint evaluation.
 */
data class GemOpticalMetrics(
    val raysTraced: Int,
    val raysEntered: Int,
    val tirRatio: Float,
    val brillianceScore: Float,
    val spectralFireScore: Float,
    val averageBounces: Float,
    val facetCount: Int
) {
    /** Overall wakefulness in [0, 1] combining TIR trapping, upward brilliance, and spectral fire. */
    val overallWakefulness: Float
        get() = (0.45f * brillianceScore + 0.35f * tirRatio + 0.20f * spectralFireScore).coerceIn(0f, 1f)
}

/**
 * Pure Kotlin Multiplatform 3D geometric optics ray tracer for faceted [BufferGeometry] meshes.
 * Performs exact Moller-Trumbore ray-triangle intersections, Snell's law refraction,
 * multi-bounce Total Internal Reflection (TIR), and red-vs-blue spectral fire evaluation.
 */
object OpticalRayTracer {

    private const val EPSILON = 1e-5f
    private const val RAY_BIAS = 1e-3f

    /**
     * Extracts world-space (or local-space) triangles from a [BufferGeometry].
     */
    fun extractTriangles(geometry: BufferGeometry): List<OpticalTriangle> {
        val pos = geometry.getAttribute("position") ?: return emptyList()
        val index = geometry.index
        val triangles = mutableListOf<OpticalTriangle>()

        fun readVertex(i: Int): Vector3 = Vector3(
            pos.getX(i),
            pos.getY(i),
            pos.getZ(i)
        )

        fun addTri(i0: Int, i1: Int, i2: Int) {
            val v0 = readVertex(i0)
            val v1 = readVertex(i1)
            val v2 = readVertex(i2)
            val e1 = Vector3(v1.x - v0.x, v1.y - v0.y, v1.z - v0.z)
            val e2 = Vector3(v2.x - v0.x, v2.y - v0.y, v2.z - v0.z)
            val n = Vector3(
                e1.y * e2.z - e1.z * e2.y,
                e1.z * e2.x - e1.x * e2.z,
                e1.x * e2.y - e1.y * e2.x
            )
            val len = n.length()
            if (len > EPSILON) {
                n.divideScalar(len)
                triangles.add(OpticalTriangle(v0, v1, v2, n))
            }
        }

        if (index != null) {
            var i = 0
            while (i + 2 < index.count) {
                addTri(index.getX(i).toInt(), index.getX(i + 1).toInt(), index.getX(i + 2).toInt())
                i += 3
            }
        } else {
            var i = 0
            while (i + 2 < pos.count) {
                addTri(i, i + 1, i + 2)
                i += 3
            }
        }
        return triangles
    }

    /**
     * Counts distinct planar facets by grouping triangles with matching plane normal + offset.
     */
    fun countDistinctFacets(triangles: List<OpticalTriangle>, normalTolerance: Float = 0.992f): Int {
        val facets = mutableListOf<Pair<Vector3, Float>>()
        for (tri in triangles) {
            val d = tri.normal.dot(tri.v0)
            val existing = facets.any { (n, dist) ->
                n.dot(tri.normal) > normalTolerance && abs(dist - d) < 0.02f
            }
            if (!existing) {
                facets.add(tri.normal to d)
            }
        }
        return facets.size
    }

    /**
     * Moller-Trumbore ray intersection against a list of [OpticalTriangle]s.
     */
    fun intersectTriangles(
        origin: Vector3,
        direction: Vector3,
        triangles: List<OpticalTriangle>,
        minDistance: Float = RAY_BIAS
    ): OpticalRayHit? {
        var bestDist = Float.POSITIVE_INFINITY
        var bestIndex = -1

        for (idx in triangles.indices) {
            val tri = triangles[idx]
            val e1x = tri.v1.x - tri.v0.x
            val e1y = tri.v1.y - tri.v0.y
            val e1z = tri.v1.z - tri.v0.z

            val e2x = tri.v2.x - tri.v0.x
            val e2y = tri.v2.y - tri.v0.y
            val e2z = tri.v2.z - tri.v0.z

            val px = direction.y * e2z - direction.z * e2y
            val py = direction.z * e2x - direction.x * e2z
            val pz = direction.x * e2y - direction.y * e2x

            val det = e1x * px + e1y * py + e1z * pz
            if (abs(det) < EPSILON) continue

            val invDet = 1f / det
            val tx = origin.x - tri.v0.x
            val ty = origin.y - tri.v0.y
            val tz = origin.z - tri.v0.z

            val u = (tx * px + ty * py + tz * pz) * invDet
            if (u < -EPSILON || u > 1f + EPSILON) continue

            val qx = ty * e1z - tz * e1y
            val qy = tz * e1x - tx * e1z
            val qz = tx * e1y - ty * e1x

            val v = (direction.x * qx + direction.y * qy + direction.z * qz) * invDet
            if (v < -EPSILON || u + v > 1f + EPSILON) continue

            val t = (e2x * qx + e2y * qy + e2z * qz) * invDet
            if (t > minDistance && t < bestDist) {
                bestDist = t
                bestIndex = idx
            }
        }

        if (bestIndex < 0) return null
        val tri = triangles[bestIndex]
        val hitPoint = Vector3(
            origin.x + direction.x * bestDist,
            origin.y + direction.y * bestDist,
            origin.z + direction.z * bestDist
        )
        return OpticalRayHit(bestDist, hitPoint, tri.normal.clone(), bestIndex)
    }

    /**
     * Traces a single ray through a crystal mesh, tracking internal bounces, TIR events,
     * and exit dispersion between 650nm (red) and 450nm (blue).
     */
    fun traceThroughMesh(
        origin: Vector3,
        direction: Vector3,
        triangles: List<OpticalTriangle>,
        medium: OpticalMedium,
        wavelengthNm: Float = 550f,
        maxBounces: Int = 8
    ): InternalRayTraceResult {
        val dir = direction.clone().normalize()
        val entryHit = intersectTriangles(origin, dir, triangles)
            ?: return InternalRayTraceResult(false, 0, 0, false, null, null, 0f)

        val nMedium = medium.refractiveIndex(wavelengthNm)
        val enterRefract = OpticalMath.refract(dir, entryHit.normal, 1f, nMedium)
        var curDir = enterRefract.direction
        var curOrigin = Vector3(
            entryHit.point.x + curDir.x * RAY_BIAS,
            entryHit.point.y + curDir.y * RAY_BIAS,
            entryHit.point.z + curDir.z * RAY_BIAS
        )

        var bounces = 0
        var tirCount = 0
        var exitDir: Vector3? = null
        var exitPoint: Vector3? = null

        for (step in 0 until maxBounces) {
            val hit = intersectTriangles(curOrigin, curDir, triangles) ?: break
            bounces++
            val exitTest = OpticalMath.refract(curDir, hit.normal, nMedium, 1f)
            if (exitTest.totalInternalReflection) {
                tirCount++
                curDir = exitTest.direction
                curOrigin = Vector3(
                    hit.point.x + curDir.x * RAY_BIAS,
                    hit.point.y + curDir.y * RAY_BIAS,
                    hit.point.z + curDir.z * RAY_BIAS
                )
            } else {
                exitDir = exitTest.direction
                exitPoint = hit.point
                break
            }
        }

        val returnedUpward = exitDir != null && exitDir.y > 0.15f && tirCount > 0
        val dispAngle = if (exitDir != null) {
            val nRed = medium.refractiveIndex(650f)
            val nBlue = medium.refractiveIndex(450f)
            val redEnter = OpticalMath.refract(dir, entryHit.normal, 1f, nRed).direction
            val blueEnter = OpticalMath.refract(dir, entryHit.normal, 1f, nBlue).direction
            val baseSpread = acos(redEnter.dot(blueEnter).coerceIn(-1f, 1f))
            baseSpread * (1f + tirCount * 0.65f)
        } else {
            0f
        }

        return InternalRayTraceResult(
            entered = true,
            internalBounces = bounces,
            tirBounces = tirCount,
            returnedUpward = returnedUpward,
            exitDirection = exitDir,
            exitPoint = exitPoint,
            dispersionAngleRad = dispAngle
        )
    }

    /**
     * Evaluates a faceted crystal or gem by tracing a grid of overhead & angled light rays
     * through [geometry] using [medium].
     */
    fun evaluateGemOptics(
        geometry: BufferGeometry,
        medium: OpticalMedium = OpticalMedium.DIAMOND,
        gridResolution: Int = 5
    ): GemOpticalMetrics {
        val triangles = extractTriangles(geometry)
        if (triangles.isEmpty()) {
            return GemOpticalMetrics(0, 0, 0f, 0f, 0f, 0f, 0)
        }
        val facetCount = countDistinctFacets(triangles)

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (tri in triangles) {
            for (v in arrayOf(tri.v0, tri.v1, tri.v2)) {
                if (v.x < minX) minX = v.x
                if (v.x > maxX) maxX = v.x
                if (v.z < minZ) minZ = v.z
                if (v.z > maxZ) maxZ = v.z
                if (v.y > maxY) maxY = v.y
            }
        }
        val spanX = max(0.1f, maxX - minX)
        val spanZ = max(0.1f, maxZ - minZ)
        val rayStartY = maxY + 1.5f

        val directions = arrayOf(
            Vector3(0f, -1f, 0f),
            Vector3(0.22f, -0.95f, 0.18f).normalize(),
            Vector3(-0.22f, -0.95f, -0.18f).normalize()
        )

        var totalTraced = 0
        var totalEntered = 0
        var totalWithTir = 0
        var totalReturnedUp = 0
        var sumBounces = 0
        var sumDispersion = 0f

        val steps = gridResolution.coerceAtLeast(3)
        for (dir in directions) {
            for (ix in 0 until steps) {
                val fx = (ix + 0.5f) / steps
                val x = minX + fx * spanX * 0.85f + spanX * 0.075f
                for (iz in 0 until steps) {
                    val fz = (iz + 0.5f) / steps
                    val z = minZ + fz * spanZ * 0.85f + spanZ * 0.075f
                    val origin = Vector3(x - dir.x * 1.2f, rayStartY, z - dir.z * 1.2f)
                    totalTraced++
                    val res = traceThroughMesh(origin, dir, triangles, medium)
                    if (res.entered) {
                        totalEntered++
                        sumBounces += res.internalBounces
                        if (res.tirBounces > 0) totalWithTir++
                        if (res.returnedUpward) totalReturnedUp++
                        sumDispersion += res.dispersionAngleRad
                    }
                }
            }
        }

        if (totalEntered == 0) {
            return GemOpticalMetrics(totalTraced, 0, 0f, 0f, 0f, 0f, facetCount)
        }

        val tirRatio = (totalWithTir.toFloat() / totalEntered).coerceIn(0f, 1f)
        val brilliance = (totalReturnedUp.toFloat() / totalEntered).coerceIn(0f, 1f)
        val avgDisp = sumDispersion / totalEntered
        val fireScore = (avgDisp * 14f).coerceIn(0f, 1f)
        val avgBounces = sumBounces.toFloat() / totalEntered

        return GemOpticalMetrics(
            raysTraced = totalTraced,
            raysEntered = totalEntered,
            tirRatio = tirRatio,
            brillianceScore = brilliance,
            spectralFireScore = fireScore,
            averageBounces = avgBounces,
            facetCount = facetCount
        )
    }
}
