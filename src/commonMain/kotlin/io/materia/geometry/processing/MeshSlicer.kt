package io.materia.geometry.processing

import io.materia.core.math.Plane
import io.materia.core.math.Vector3
import io.materia.geometry.BufferAttribute
import io.materia.geometry.BufferGeometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Result of slicing a [BufferGeometry] with a cutting [Plane].
 */
data class MeshSliceResult(
    val geometry: BufferGeometry,
    val wasSliced: Boolean,
    val capVertexCount: Int,
    val capArea: Float,
    val triangleCount: Int
)

/**
 * Real-time half-space plane slicer for closed convex / faceted [BufferGeometry] meshes.
 *
 * Keeps the portion of the mesh on the negative side of [plane] (`normal · P + constant <= 0`),
 * clips straddling triangles along the plane, triangulates the newly exposed planar facet cap,
 * and emits crisp flat-shaded per-face normals suitable for real-time gem cutting.
 */
object MeshSlicer {

    private const val EPSILON = 1e-5f

    /**
     * Slices [geometry] by removing all geometry on the positive side of [plane]
     * (`plane.normal · P + plane.constant > 0`) and capping the cut with a flat planar facet.
     */
    fun slice(geometry: BufferGeometry, plane: Plane): MeshSliceResult {
        val pos = geometry.getAttribute("position")
            ?: return MeshSliceResult(geometry, false, 0, 0f, 0)

        val unitPlane = plane.clone().normalize()
        val index = geometry.index

        fun vertexAt(i: Int): Vector3 = Vector3(pos.getX(i), pos.getY(i), pos.getZ(i))
        fun signedDistance(v: Vector3): Float = unitPlane.normal.dot(v) + unitPlane.constant

        val keptTriangles = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        val cutPoints = mutableListOf<Vector3>()
        var anyClipped = false

        fun processTriangle(a: Vector3, b: Vector3, c: Vector3) {
            val da = signedDistance(a)
            val db = signedDistance(b)
            val dc = signedDistance(c)

            val verts = arrayOf(a, b, c)
            val dists = floatArrayOf(da, db, dc)

            val insideCount = dists.count { it <= EPSILON }
            if (insideCount == 0) {
                anyClipped = true
                return
            }
            if (insideCount == 3) {
                keptTriangles.add(Triple(a, b, c))
                return
            }

            anyClipped = true
            // Sutherland-Hodgman clip against half-space d <= 0
            val poly = mutableListOf<Vector3>()
            for (i in 0 until 3) {
                val curr = verts[i]
                val next = verts[(i + 1) % 3]
                val dcCurr = dists[i]
                val dcNext = dists[(i + 1) % 3]
                val currInside = dcCurr <= EPSILON
                val nextInside = dcNext <= EPSILON

                if (currInside) {
                    poly.add(curr)
                }
                if (currInside != nextInside) {
                    val denom = dcCurr - dcNext
                    val t = if (abs(denom) > 1e-8f) (dcCurr / denom).coerceIn(0f, 1f) else 0.5f
                    val intersection = Vector3(
                        curr.x + (next.x - curr.x) * t,
                        curr.y + (next.y - curr.y) * t,
                        curr.z + (next.z - curr.z) * t
                    )
                    poly.add(intersection)
                    cutPoints.add(intersection)
                }
            }

            if (poly.size >= 3) {
                for (i in 1 until poly.size - 1) {
                    keptTriangles.add(Triple(poly[0], poly[i], poly[i + 1]))
                }
            }
        }

        if (index != null) {
            var i = 0
            while (i + 2 < index.count) {
                processTriangle(
                    vertexAt(index.getX(i).toInt()),
                    vertexAt(index.getX(i + 1).toInt()),
                    vertexAt(index.getX(i + 2).toInt())
                )
                i += 3
            }
        } else {
            var i = 0
            while (i + 2 < pos.count) {
                processTriangle(vertexAt(i), vertexAt(i + 1), vertexAt(i + 2))
                i += 3
            }
        }

        if (!anyClipped || keptTriangles.isEmpty()) {
            return MeshSliceResult(
                geometry = geometry,
                wasSliced = false,
                capVertexCount = 0,
                capArea = 0f,
                triangleCount = keptTriangles.size
            )
        }

        // Deduplicate cut polygon vertices and sort angularly around the cap centroid
        val uniqueCap = deduplicatePoints(cutPoints, 1e-3f)
        var capArea = 0f
        if (uniqueCap.size >= 3) {
            val centroid = Vector3(0f, 0f, 0f)
            for (p in uniqueCap) {
                centroid.x += p.x
                centroid.y += p.y
                centroid.z += p.z
            }
            centroid.divideScalar(uniqueCap.size.toFloat())

            // Build orthonormal basis (u, v) on the cutting plane
            val n = unitPlane.normal
            val ref = if (abs(n.y) < 0.9f) Vector3(0f, 1f, 0f) else Vector3(1f, 0f, 0f)
            val uAxis = Vector3(
                ref.y * n.z - ref.z * n.y,
                ref.z * n.x - ref.x * n.z,
                ref.x * n.y - ref.y * n.x
            ).normalize()
            val vAxis = Vector3(
                n.y * uAxis.z - n.z * uAxis.y,
                n.z * uAxis.x - n.x * uAxis.z,
                n.x * uAxis.y - n.y * uAxis.x
            ).normalize()

            val sorted = uniqueCap.sortedBy { p ->
                val dx = p.x - centroid.x
                val dy = p.y - centroid.y
                val dz = p.z - centroid.z
                val u = dx * uAxis.x + dy * uAxis.y + dz * uAxis.z
                val v = dx * vAxis.x + dy * vAxis.y + dz * vAxis.z
                atan2(v, u)
            }

            // Fan-triangulate the planar cap with outward normal = +plane.normal
            for (i in sorted.indices) {
                val p1 = sorted[i]
                val p2 = sorted[(i + 1) % sorted.size]
                // Verify winding matches plane.normal
                val e1 = Vector3(p1.x - centroid.x, p1.y - centroid.y, p1.z - centroid.z)
                val e2 = Vector3(p2.x - centroid.x, p2.y - centroid.y, p2.z - centroid.z)
                val cross = Vector3(
                    e1.y * e2.z - e1.z * e2.y,
                    e1.z * e2.x - e1.x * e2.z,
                    e1.x * e2.y - e1.y * e2.x
                )
                val triArea = 0.5f * cross.length()
                capArea += triArea
                if (cross.dot(n) >= 0f) {
                    keptTriangles.add(Triple(centroid.clone(), p1.clone(), p2.clone()))
                } else {
                    keptTriangles.add(Triple(centroid.clone(), p2.clone(), p1.clone()))
                }
            }
        }

        val outGeometry = buildFlatFacetedGeometry(keptTriangles)
        return MeshSliceResult(
            geometry = outGeometry,
            wasSliced = true,
            capVertexCount = uniqueCap.size,
            capArea = capArea,
            triangleCount = keptTriangles.size
        )
    }

    /**
     * Builds a non-indexed flat-faceted [BufferGeometry] with crisp per-triangle normals and UVs.
     */
    fun buildFlatFacetedGeometry(triangles: List<Triple<Vector3, Vector3, Vector3>>): BufferGeometry {
        val vertexCount = triangles.size * 3
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)

        var pIdx = 0
        var uvIdx = 0
        for ((a, b, c) in triangles) {
            val e1x = b.x - a.x
            val e1y = b.y - a.y
            val e1z = b.z - a.z
            val e2x = c.x - a.x
            val e2y = c.y - a.y
            val e2z = c.z - a.z
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len > 1e-7f) {
                nx /= len; ny /= len; nz /= len
            } else {
                nx = 0f; ny = 1f; nz = 0f
            }

            for (v in arrayOf(a, b, c)) {
                positions[pIdx] = v.x
                positions[pIdx + 1] = v.y
                positions[pIdx + 2] = v.z
                normals[pIdx] = nx
                normals[pIdx + 1] = ny
                normals[pIdx + 2] = nz
                pIdx += 3

                uvs[uvIdx] = (v.x * 0.5f + 0.5f).coerceIn(0f, 1f)
                uvs[uvIdx + 1] = (v.z * 0.5f + 0.5f).coerceIn(0f, 1f)
                uvIdx += 2
            }
        }

        return BufferGeometry().apply {
            setAttribute("position", BufferAttribute(positions, 3))
            setAttribute("normal", BufferAttribute(normals, 3))
            setAttribute("uv", BufferAttribute(uvs, 2))
            computeBoundingBox()
            computeBoundingSphere()
        }
    }

    private fun deduplicatePoints(points: List<Vector3>, tolerance: Float): List<Vector3> {
        val tolSq = tolerance * tolerance
        val unique = mutableListOf<Vector3>()
        for (p in points) {
            val dup = unique.any { u ->
                val dx = u.x - p.x
                val dy = u.y - p.y
                val dz = u.z - p.z
                dx * dx + dy * dy + dz * dz < tolSq
            }
            if (!dup) unique.add(p)
        }
        return unique
    }
}
