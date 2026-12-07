package io.materia.geometry.primitives

import io.materia.core.math.Vector3
import io.materia.geometry.BufferAttribute
import io.materia.geometry.BufferGeometry
import io.materia.geometry.processing.MeshSlicer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Procedural optical geometries designed for refraction, dispersion, caustics, gem cutting,
 * and macro inspection demos.
 */
object OpticalGeometries {

    /**
     * Equilateral triangular optical prism (flat-shaded crisp facets).
     */
    fun triangularPrism(radius: Float = 0.65f, length: Float = 1.45f): BufferGeometry {
        val halfL = length * 0.5f
        val angles = floatArrayOf(
            (PI / 2.0).toFloat(),
            (PI / 2.0 + 2.0 * PI / 3.0).toFloat(),
            (PI / 2.0 + 4.0 * PI / 3.0).toFloat()
        )
        val front = Array(3) { i ->
            Vector3(cos(angles[i]) * radius, sin(angles[i]) * radius + radius * 0.5f, halfL)
        }
        val back = Array(3) { i ->
            Vector3(cos(angles[i]) * radius, sin(angles[i]) * radius + radius * 0.5f, -halfL)
        }

        val tris = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        // Front & back caps
        tris.add(Triple(front[0], front[1], front[2]))
        tris.add(Triple(back[0], back[2], back[1]))
        // 3 rectangular side faces
        for (i in 0 until 3) {
            val j = (i + 1) % 3
            tris.add(Triple(front[i], back[i], back[j]))
            tris.add(Triple(front[i], back[j], front[j]))
        }
        return MeshSlicer.buildFlatFacetedGeometry(tris)
    }

    /**
     * Smooth biconvex optical lens.
     */
    fun biconvexLens(
        radius: Float = 0.68f,
        thickness: Float = 0.34f,
        radialSegments: Int = 36,
        ringSegments: Int = 10
    ): BufferGeometry {
        val positions = mutableListOf<Float>()
        val normals = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()

        fun addHemisphere(topSign: Float) {
            val baseIndex = positions.size / 3
            for (r in 0..ringSegments) {
                val frac = r.toFloat() / ringSegments
                val rad = frac * radius
                // Spherical cap profile: y = halfT * (1 - frac^2)
                val y = topSign * (thickness * 0.5f) * (1f - frac * frac)
                val slope = topSign * (-thickness * frac / (radius * radius))
                for (s in 0..radialSegments) {
                    val theta = (s.toFloat() / radialSegments) * (2f * PI.toFloat())
                    val cx = cos(theta)
                    val sz = sin(theta)
                    positions.add(cx * rad)
                    positions.add(y + thickness * 0.5f)
                    positions.add(sz * rad)

                    val nx = -slope * cx
                    val ny = topSign
                    val nz = -slope * sz
                    val nLen = sqrt(nx * nx + ny * ny + nz * nz)
                    normals.add(nx / nLen)
                    normals.add(ny / nLen)
                    normals.add(nz / nLen)

                    uvs.add(0.5f + cx * frac * 0.5f)
                    uvs.add(0.5f + sz * frac * 0.5f)
                }
            }

            val stride = radialSegments + 1
            for (r in 0 until ringSegments) {
                for (s in 0 until radialSegments) {
                    val a = baseIndex + r * stride + s
                    val b = a + stride
                    val c = b + 1
                    val d = a + 1
                    if (topSign > 0f) {
                        indices.add(a); indices.add(c); indices.add(b)
                        indices.add(a); indices.add(d); indices.add(c)
                    } else {
                        indices.add(a); indices.add(b); indices.add(c)
                        indices.add(a); indices.add(c); indices.add(d)
                    }
                }
            }
        }

        addHemisphere(1f)
        addHemisphere(-1f)

        return BufferGeometry().apply {
            setAttribute("position", BufferAttribute(positions.toFloatArray(), 3))
            setAttribute("normal", BufferAttribute(normals.toFloatArray(), 3))
            setAttribute("uv", BufferAttribute(uvs.toFloatArray(), 2))
            setIndex(BufferAttribute(indices.map { it.toFloat() }.toFloatArray(), 1))
            computeBoundingBox()
            computeBoundingSphere()
        }
    }

    /**
     * Classic Round Brilliant-Cut Diamond geometry (table, star/bezel crown facets, girdle, pavilion, culet).
     */
    fun brilliantDiamond(radius: Float = 1.0f, facets: Int = 16): BufferGeometry {
        val crownHeight = radius * 0.32f
        val tableRadius = radius * 0.56f
        val midCrownRadius = radius * 0.80f
        val midCrownY = radius * 0.17f
        val girdleTopY = radius * 0.03f
        val girdleBottomY = -radius * 0.03f
        val pavilionDepth = -radius * 0.86f

        val tableCenter = Vector3(0f, crownHeight, 0f)
        val culet = Vector3(0f, pavilionDepth, 0f)

        val tableRing = Array(facets) { i ->
            val a = (i.toFloat() / facets) * (2f * PI.toFloat())
            Vector3(cos(a) * tableRadius, crownHeight, sin(a) * tableRadius)
        }
        val midCrownRing = Array(facets) { i ->
            val a = ((i + 0.5f) / facets) * (2f * PI.toFloat())
            Vector3(cos(a) * midCrownRadius, midCrownY, sin(a) * midCrownRadius)
        }
        val girdleTop = Array(facets) { i ->
            val a = (i.toFloat() / facets) * (2f * PI.toFloat())
            Vector3(cos(a) * radius, girdleTopY, sin(a) * radius)
        }
        val girdleBottom = Array(facets) { i ->
            val a = (i.toFloat() / facets) * (2f * PI.toFloat())
            Vector3(cos(a) * radius, girdleBottomY, sin(a) * radius)
        }

        val tris = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        for (i in 0 until facets) {
            val next = (i + 1) % facets
            // Flat table
            tris.add(Triple(tableCenter, tableRing[next], tableRing[i]))
            // Star facets
            tris.add(Triple(tableRing[i], tableRing[next], midCrownRing[i]))
            // Bezel & upper girdle facets
            tris.add(Triple(tableRing[i], midCrownRing[i], girdleTop[i]))
            tris.add(Triple(midCrownRing[i], tableRing[next], girdleTop[next]))
            tris.add(Triple(midCrownRing[i], girdleTop[next], girdleTop[i]))
            // Thin girdle band
            tris.add(Triple(girdleTop[i], girdleTop[next], girdleBottom[next]))
            tris.add(Triple(girdleTop[i], girdleBottom[next], girdleBottom[i]))
            // Steep pavilion facets converging to culet (ideal ~40.75° TIR angle)
            tris.add(Triple(girdleBottom[i], girdleBottom[next], culet))
        }
        return MeshSlicer.buildFlatFacetedGeometry(tris)
    }

    /**
     * Rough, organically perturbed cloudy crystal boulder — starting stone for Live Gem Cutter.
     */
    fun roughCrystal(radius: Float = 1.05f): BufferGeometry {
        // Start from a subdivided icosahedron with deterministic organic displacement
        val t = (1f + sqrt(5f)) * 0.5f
        val baseVerts = listOf(
            Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
            Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
            Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f)
        ).map { it.normalize() }

        val baseFaces = listOf(
            Triple(0, 11, 5), Triple(0, 5, 1), Triple(0, 1, 7), Triple(0, 7, 10), Triple(0, 10, 11),
            Triple(1, 5, 9), Triple(5, 11, 4), Triple(11, 10, 2), Triple(10, 7, 6), Triple(7, 1, 8),
            Triple(3, 9, 4), Triple(3, 4, 2), Triple(3, 2, 6), Triple(3, 6, 8), Triple(3, 8, 9),
            Triple(4, 9, 5), Triple(2, 4, 11), Triple(6, 2, 10), Triple(8, 6, 7), Triple(9, 8, 1)
        )

        fun perturb(v: Vector3): Vector3 {
            val n = v.clone().normalize()
            val wobble = 1.0f +
                0.13f * sin(n.x * 3.7f + n.y * 2.1f) +
                0.09f * cos(n.z * 4.3f - n.x * 1.9f) +
                0.06f * sin(n.y * 5.5f + n.z * 3.2f)
            return Vector3(n.x * radius * wobble, n.y * radius * wobble * 1.08f, n.z * radius * wobble)
        }

        // Subdivide once (80 triangles) so slicing produces rich crisp planar facets
        val tris = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        for ((i0, i1, i2) in baseFaces) {
            val a = baseVerts[i0]
            val b = baseVerts[i1]
            val c = baseVerts[i2]
            val ab = Vector3(a.x + b.x, a.y + b.y, a.z + b.z).normalize()
            val bc = Vector3(b.x + c.x, b.y + c.y, b.z + c.z).normalize()
            val ca = Vector3(c.x + a.x, c.y + a.y, c.z + a.z).normalize()

            val pa = perturb(a); val pb = perturb(b); val pc = perturb(c)
            val pab = perturb(ab); val pbc = perturb(bc); val pca = perturb(ca)
            tris.add(Triple(pa, pab, pca))
            tris.add(Triple(pb, pbc, pab))
            tris.add(Triple(pc, pca, pbc))
            tris.add(Triple(pab, pbc, pca))
        }
        return MeshSlicer.buildFlatFacetedGeometry(tris)
    }

    /**
     * Smooth organic puddle of liquid mercury with surface-tension menisci and subtle lobes.
     */
    fun mercuryPuddle(
        radius: Float = 1.25f,
        height: Float = 0.38f,
        rings: Int = 28,
        segments: Int = 56
    ): BufferGeometry {
        val positions = mutableListOf<Float>()
        val normals = mutableListOf<Float>()
        val uvs = mutableListOf<Float>()
        val indices = mutableListOf<Int>()

        fun puddleSurface(u: Float, theta: Float): Vector3 {
            // Organic multi-lobe silhouette
            val lobe = 1.0f +
                0.15f * sin(theta * 3f + 0.5f) +
                0.08f * cos(theta * 5f - 0.8f) +
                0.04f * sin(theta * 2f)
            val r = u * radius * lobe
            // High surface-tension dome: flat top, rounded steep meniscus edge
            val dome = sqrt((1f - u * u * u * u).coerceAtLeast(0f))
            val ripple = 0.015f * sin(u * 10f + theta * 2f) * (1f - u)
            val y = height * dome + ripple
            return Vector3(cos(theta) * r, y, sin(theta) * r)
        }

        val epsU = 0.01f
        val epsT = 0.02f
        for (i in 0..rings) {
            val u = (i.toFloat() / rings).coerceIn(0.001f, 0.999f)
            for (j in 0..segments) {
                val theta = (j.toFloat() / segments) * (2f * PI.toFloat())
                val p = puddleSurface(u, theta)
                val pu = puddleSurface((u + epsU).coerceAtMost(0.9995f), theta)
                val pt = puddleSurface(u, theta + epsT)

                val du = Vector3(pu.x - p.x, pu.y - p.y, pu.z - p.z)
                val dt = Vector3(pt.x - p.x, pt.y - p.y, pt.z - p.z)
                val n = Vector3(
                    dt.y * du.z - dt.z * du.y,
                    dt.z * du.x - dt.x * du.z,
                    dt.x * du.y - dt.y * du.x
                )
                val len = n.length()
                if (len > 1e-6f) n.divideScalar(len) else n.set(0f, 1f, 0f)
                if (n.y < 0f && u < 0.85f) n.set(-n.x, -n.y, -n.z)

                positions.add(p.x); positions.add(p.y); positions.add(p.z)
                normals.add(n.x); normals.add(n.y); normals.add(n.z)
                uvs.add(0.5f + cos(theta) * u * 0.5f)
                uvs.add(0.5f + sin(theta) * u * 0.5f)
            }
        }

        val stride = segments + 1
        for (i in 0 until rings) {
            for (j in 0 until segments) {
                val a = i * stride + j
                val b = a + stride
                val c = b + 1
                val d = a + 1
                indices.add(a); indices.add(c); indices.add(b)
                indices.add(a); indices.add(d); indices.add(c)
            }
        }

        return BufferGeometry().apply {
            setAttribute("position", BufferAttribute(positions.toFloatArray(), 3))
            setAttribute("normal", BufferAttribute(normals.toFloatArray(), 3))
            setAttribute("uv", BufferAttribute(uvs.toFloatArray(), 2))
            setIndex(BufferAttribute(indices.map { it.toFloat() }.toFloatArray(), 1))
            computeBoundingBox()
            computeBoundingSphere()
        }
    }

    /**
     * Cut glass marble: precision-faceted spherical crystal (24-sided cut globe) with flat micro-facets
     * that catch crisp glints and throw prismatic dispersion.
     */
    fun cutGlassMarble(radius: Float = 1.0f, bands: Int = 10, sectors: Int = 20): BufferGeometry {
        val tris = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        fun pt(lat: Float, lon: Float): Vector3 {
            val cl = cos(lat)
            return Vector3(
                cl * cos(lon) * radius,
                sin(lat) * radius,
                cl * sin(lon) * radius
            )
        }
        for (b in 0 until bands) {
            val lat0 = -PI.toFloat() * 0.5f + (b.toFloat() / bands) * PI.toFloat()
            val lat1 = -PI.toFloat() * 0.5f + ((b + 1).toFloat() / bands) * PI.toFloat()
            val twist0 = if (b % 2 == 1) (PI.toFloat() / sectors) else 0f
            val twist1 = if ((b + 1) % 2 == 1) (PI.toFloat() / sectors) else 0f
            for (s in 0 until sectors) {
                val lon0 = (s.toFloat() / sectors) * (2f * PI.toFloat())
                val lon1 = ((s + 1).toFloat() / sectors) * (2f * PI.toFloat())
                val p00 = pt(lat0, lon0 + twist0)
                val p10 = pt(lat0, lon1 + twist0)
                val p01 = pt(lat1, lon0 + twist1)
                val p11 = pt(lat1, lon1 + twist1)
                if (b > 0) tris.add(Triple(p00, p10, p11))
                if (b < bands - 1) tris.add(Triple(p00, p11, p01))
            }
        }
        return MeshSlicer.buildFlatFacetedGeometry(tris)
    }

    /**
     * Floating elongated hexagonal crystal shard for the Acoustic Crystal Toy.
     */
    fun crystalShard(radius: Float = 0.28f, height: Float = 0.95f): BufferGeometry {
        val sides = 6
        val halfH = height * 0.34f
        val tipTop = Vector3(0f, height * 0.62f, 0f)
        val tipBot = Vector3(0f, -height * 0.58f, 0f)
        val topRing = Array(sides) { i ->
            val a = (i.toFloat() / sides) * (2f * PI.toFloat())
            Vector3(cos(a) * radius, halfH, sin(a) * radius)
        }
        val botRing = Array(sides) { i ->
            val a = (i.toFloat() / sides) * (2f * PI.toFloat())
            Vector3(cos(a) * radius * 0.88f, -halfH, sin(a) * radius * 0.88f)
        }
        val tris = mutableListOf<Triple<Vector3, Vector3, Vector3>>()
        for (i in 0 until sides) {
            val next = (i + 1) % sides
            tris.add(Triple(tipTop, topRing[next], topRing[i]))
            tris.add(Triple(topRing[i], topRing[next], botRing[next]))
            tris.add(Triple(topRing[i], botRing[next], botRing[i]))
            tris.add(Triple(botRing[i], botRing[next], tipBot))
        }
        return MeshSlicer.buildFlatFacetedGeometry(tris)
    }
}
