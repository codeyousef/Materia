package io.materia.examples.optics

import io.materia.camera.PerspectiveCamera
import io.materia.core.math.Color
import io.materia.core.math.Vector3
import io.materia.core.scene.Background
import io.materia.core.scene.Mesh
import io.materia.core.scene.Scene
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.geometry.primitives.PlaneGeometry
import io.materia.geometry.primitives.SphereGeometry
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.material.MeshBasicMaterial
import io.materia.material.MeshPhysicalMaterial
import io.materia.optics.CausticBody
import io.materia.optics.CausticBodyKind
import io.materia.optics.CausticsProjector
import io.materia.optics.CausticsSurfaceMode
import io.materia.optics.OpticalMedium
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Demo 1: Sunlit Caustics Sandbox
 *
 * A bright, clean studio tabletop (or shallow sunlit water surface) where users drop, move,
 * rotate, and resize crystal prisms, convex lenses, and faceted stones while dragging a single
 * sun/spotlight to watch real-time overlapping rainbow caustics dance across the surface.
 */
class SunlitCausticsDemo : OpticsDemo {
    override val id: OpticsDemoId = OpticsDemoId.SUNLIT_CAUSTICS

    override val scene: Scene = Scene().apply {
        background = Background.Color(Color(0.95f, 0.94f, 0.91f))
        userData[ProceduralEnvironmentPreset.SCENE_USER_DATA_KEY] = ProceduralEnvironmentPreset.BRIGHT_STUDIO
    }

    override val camera: PerspectiveCamera = PerspectiveCamera(
        fov = 44f,
        aspect = 16f / 9f,
        near = 0.1f,
        far = 60f
    ).apply {
        position.set(0f, 6.2f, 6.4f)
        lookAt(Vector3(0f, 0.1f, 0f))
    }

    val projector = CausticsProjector(width = 192, height = 192, worldExtent = 8.4f)

    var surfaceMode: CausticsSurfaceMode = CausticsSurfaceMode.STUDIO_TABLE
        private set

    var sunAzimuthRad: Float = 0.65f
        private set
    var sunElevationRad: Float = 0.92f
        private set

    private val _bodies = mutableListOf<CausticBody>()
    val bodies: List<CausticBody> get() = _bodies

    var selectedBodyId: String? = null
        private set

    private val bodyMeshes = mutableMapOf<String, Mesh>()
    private val tableMaterial = MeshBasicMaterial().apply {
        color = Color.WHITE
        map = projector.texture
    }
    private val tableMesh = Mesh(PlaneGeometry(8.4f, 8.4f), tableMaterial).apply {
        name = "sunlit-table"
        rotation.x = (-PI / 2.0).toFloat()
        position.y = 0f
    }

    private val sunOrbMaterial = MeshBasicMaterial().apply {
        color = Color(1.0f, 0.95f, 0.72f)
    }
    private val sunOrbMesh = Mesh(SphereGeometry(0.22f, 16, 12), sunOrbMaterial).apply {
        name = "sun-handle"
    }

    private var elapsedSeconds = 0f
    private var causticsDirty = true
    private var nextIdCounter = 1

    init {
        scene.add(tableMesh)
        scene.add(sunOrbMesh)
        resetDefaultArrangement()
    }

    fun resetDefaultArrangement() {
        clearBodies()
        dropBody(CausticBodyKind.PRISM, -1.45f, -0.35f, rotationY = 0.35f, scale = 1.05f)
        dropBody(CausticBodyKind.CONVEX_LENS, 1.35f, -0.55f, rotationY = 0f, scale = 1.0f)
        dropBody(CausticBodyKind.FACETED_CRYSTAL, 0.05f, 1.15f, rotationY = 0.4f, scale = 0.95f)
        selectedBodyId = _bodies.firstOrNull()?.id
        causticsDirty = true
        recomputeCaustics()
    }

    fun clearBodies() {
        for (mesh in bodyMeshes.values) {
            scene.remove(mesh)
        }
        bodyMeshes.clear()
        _bodies.clear()
        selectedBodyId = null
        causticsDirty = true
    }

    fun dropBody(
        kind: CausticBodyKind,
        x: Float = (((nextIdCounter * 1.37f) % 3.6f) - 1.8f),
        z: Float = (((nextIdCounter * 0.91f) % 3.0f) - 1.5f),
        rotationY: Float = 0.25f * nextIdCounter,
        scale: Float = 1.0f
    ): CausticBody {
        val bodyId = "body-${nextIdCounter++}"
        val medium = when (kind) {
            CausticBodyKind.PRISM -> OpticalMedium.FLINT_GLASS
            CausticBodyKind.CONVEX_LENS -> OpticalMedium.CROWN_GLASS
            CausticBodyKind.FACETED_CRYSTAL -> OpticalMedium.DIAMOND
        }
        val body = CausticBody(
            id = bodyId,
            kind = kind,
            positionX = x.coerceIn(-3.1f, 3.1f),
            positionZ = z.coerceIn(-3.1f, 3.1f),
            rotationY = rotationY,
            scale = scale.coerceIn(0.5f, 1.9f),
            medium = medium
        )
        _bodies.add(body)
        selectedBodyId = body.id

        val geometry = when (kind) {
            CausticBodyKind.PRISM -> OpticalGeometries.triangularPrism()
            CausticBodyKind.CONVEX_LENS -> OpticalGeometries.biconvexLens()
            CausticBodyKind.FACETED_CRYSTAL -> OpticalGeometries.brilliantDiamond(radius = 0.62f, facets = 12)
        }
        val material = when (kind) {
            CausticBodyKind.PRISM -> MeshPhysicalMaterial.crystalGlass(
                color = Color(0.95f, 0.98f, 1.0f),
                ior = 1.62f,
                dispersion = 0.72f
            )
            CausticBodyKind.CONVEX_LENS -> MeshPhysicalMaterial.crystalGlass(
                color = Color(0.93f, 0.99f, 0.98f),
                ior = 1.52f,
                dispersion = 0.42f
            )
            CausticBodyKind.FACETED_CRYSTAL -> MeshPhysicalMaterial.diamond(
                color = Color(0.98f, 0.99f, 1.0f),
                dispersion = 0.92f,
                internalBrilliance = 0.85f
            )
        }

        val mesh = Mesh(geometry, material).apply {
            name = bodyId
        }
        bodyMeshes[bodyId] = mesh
        syncBodyTransform(body)
        scene.add(mesh)
        causticsDirty = true
        return body
    }

    fun setSurfaceMode(mode: CausticsSurfaceMode) {
        if (surfaceMode == mode) return
        surfaceMode = mode
        scene.background = if (mode == CausticsSurfaceMode.STUDIO_TABLE) {
            Background.Color(Color(0.95f, 0.94f, 0.91f))
        } else {
            Background.Color(Color(0.80f, 0.91f, 0.95f))
        }
        causticsDirty = true
    }

    fun setSunAngles(azimuthRad: Float, elevationRad: Float) {
        sunAzimuthRad = azimuthRad
        sunElevationRad = elevationRad.coerceIn(0.32f, 1.38f)
        causticsDirty = true
    }

    fun selectBody(id: String?) {
        selectedBodyId = if (id != null && _bodies.any { it.id == id }) id else null
    }

    fun moveSelected(x: Float, z: Float) {
        val body = selectedBody() ?: return
        body.positionX = x.coerceIn(-3.1f, 3.1f)
        body.positionZ = z.coerceIn(-3.1f, 3.1f)
        syncBodyTransform(body)
        causticsDirty = true
    }

    fun rotateSelected(deltaRad: Float) {
        val body = selectedBody() ?: return
        body.rotationY += deltaRad
        syncBodyTransform(body)
        causticsDirty = true
    }

    fun setSelectedScale(scale: Float) {
        val body = selectedBody() ?: return
        body.scale = scale.coerceIn(0.5f, 1.9f)
        syncBodyTransform(body)
        causticsDirty = true
    }

    fun selectedBody(): CausticBody? = _bodies.firstOrNull { it.id == selectedBodyId }

    fun currentLightDirection(): Vector3 {
        val cosEl = cos(sunElevationRad)
        return Vector3(
            cos(sunAzimuthRad) * cosEl,
            sin(sunElevationRad),
            sin(sunAzimuthRad) * cosEl
        ).normalize()
    }

    override fun onPointerClick(ndcX: Float, ndcY: Float) {
        val worldX = ndcX * 4.0f
        val worldZ = -ndcY * 3.8f
        var best: CausticBody? = null
        var bestDist = 1.35f
        for (b in _bodies) {
            val dx = b.positionX - worldX
            val dz = b.positionZ - worldZ
            val d = sqrt(dx * dx + dz * dz)
            if (d < bestDist) {
                bestDist = d
                best = b
            }
        }
        if (best != null) {
            selectedBodyId = best.id
        }
    }

    override fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean) {
        if (shiftKey && selectedBody() != null) {
            val b = selectedBody()!!
            moveSelected(b.positionX + dx * 5.0f, b.positionZ + dy * 5.0f)
        } else {
            // Dragging directly sweeps the sun/spotlight across the studio!
            setSunAngles(sunAzimuthRad + dx * 3.2f, sunElevationRad - dy * 1.6f)
        }
    }

    override fun update(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        elapsedSeconds += dt
        val lightDir = currentLightDirection()
        scene.userData["keyLightDirection"] = lightDir
        scene.userData["keyLightColor"] = Color(1.0f, 0.97f, 0.90f)
        sunOrbMesh.position.set(lightDir.x * 4.4f, lightDir.y * 4.4f, lightDir.z * 4.4f)

        if (causticsDirty || surfaceMode == CausticsSurfaceMode.SHALLOW_WATER) {
            recomputeCaustics()
            causticsDirty = false
        }
    }

    fun recomputeCaustics() {
        projector.update(
            bodies = _bodies,
            lightDirection = currentLightDirection(),
            surfaceMode = surfaceMode,
            timeSeconds = elapsedSeconds,
            causticIntensity = 1.15f
        )
    }

    private fun syncBodyTransform(body: CausticBody) {
        val mesh = bodyMeshes[body.id] ?: return
        val yOffset = when (body.kind) {
            CausticBodyKind.PRISM -> 0.02f
            CausticBodyKind.CONVEX_LENS -> 0.04f
            CausticBodyKind.FACETED_CRYSTAL -> 0.56f * body.scale
        }
        mesh.position.set(body.positionX, yOffset, body.positionZ)
        mesh.rotation.y = body.rotationY
        mesh.scale.set(body.scale, body.scale, body.scale)
    }

    override fun statusSummary(): String {
        val azDeg = ((sunAzimuthRad * 180f / PI.toFloat()).roundToInt() % 360 + 360) % 360
        val elDeg = (sunElevationRad * 180f / PI.toFloat()).roundToInt()
        val surf = if (surfaceMode == CausticsSurfaceMode.STUDIO_TABLE) "Sunlit Studio Table" else "Shallow Water"
        return "$surf • ${_bodies.size} optical bodies • Sun ${azDeg}° / ${elDeg}°"
    }
}
