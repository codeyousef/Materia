package io.materia.examples.optics

import io.materia.camera.PerspectiveCamera
import io.materia.core.math.Color
import io.materia.core.math.Plane
import io.materia.core.math.Vector3
import io.materia.core.scene.Background
import io.materia.core.scene.Mesh
import io.materia.core.scene.Scene
import io.materia.geometry.BufferGeometry
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.geometry.processing.MeshSlicer
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.material.MeshPhysicalMaterial
import io.materia.optics.GemOpticalMetrics
import io.materia.optics.OpticalMedium
import io.materia.optics.OpticalRayTracer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Demo 2: Live Gem Cutter
 *
 * Starts with a rough, cloudy crystal. Every flat plane cut updates the internal geometry in real
 * time via [MeshSlicer] and re-evaluates Total Internal Reflection (TIR), brilliance, and spectral
 * fire via [OpticalRayTracer], visibly waking the stone up from dull cloudy glass to a blazing gem.
 */
class LiveGemCutterDemo : OpticsDemo {
    override val id: OpticsDemoId = OpticsDemoId.LIVE_GEM_CUTTER

    override val scene: Scene = Scene().apply {
        background = Background.Color(Color(0.92f, 0.91f, 0.89f))
        userData[ProceduralEnvironmentPreset.SCENE_USER_DATA_KEY] = ProceduralEnvironmentPreset.SUNLIT_WINDOW
    }

    override val camera: PerspectiveCamera = PerspectiveCamera(
        fov = 40f,
        aspect = 16f / 9f,
        near = 0.1f,
        far = 40f
    ).apply {
        position.set(0f, 1.5f, 3.6f)
        lookAt(Vector3.ZERO)
    }

    private val gemMaterial = MeshPhysicalMaterial(
        color = Color(0.84f, 0.87f, 0.90f),
        metalness = 0f,
        roughness = 0.44f,
        clearcoat = 0.15f,
        clearcoatRoughness = 0.35f,
        transmission = 0.48f,
        thickness = 1.2f,
        ior = 1.48f,
        dispersion = 0.06f,
        internalBrilliance = 0.02f,
        flatShading = true,
        transparent = true,
        opacity = 0.94f,
        name = "LiveCutGemMaterial"
    )

    private var currentGeometry: BufferGeometry = OpticalGeometries.roughCrystal()
    private val undoStack = mutableListOf<BufferGeometry>()

    /** Half-space planes (`normal · P <= -constant`) representing the live convex crystal for GPU ray tracing. */
    private val initialRoughPlanes: List<Plane> = buildRoughCrystalPlanes()
    private val userCutPlanes = mutableListOf<Plane>()

    val activePlanes: List<Plane>
        get() = initialRoughPlanes + userCutPlanes

    val gemMesh: Mesh = Mesh(currentGeometry, gemMaterial).apply {
        name = "live-gem"
    }

    var metrics: GemOpticalMetrics = OpticalRayTracer.evaluateGemOptics(currentGeometry, OpticalMedium.ROUGH_CRYSTAL)
        private set

    var cutsApplied: Int = 0
        private set

    var orbitYaw: Float = 0.4f
    var orbitPitch: Float = 0.36f
    var autoSpin: Boolean = true

    init {
        scene.add(gemMesh)
        updateMaterialFromOptics()
    }

    /**
     * Slices the crystal along a plane defined by outward normal [normal] and signed offset [depth]
     * from origin (`normal · P <= depth` is kept).
     */
    fun applyPlaneCut(normal: Vector3, depth: Float): Boolean {
        val unitN = normal.clone().normalize()
        val plane = Plane(unitN, -depth)
        val result = MeshSlicer.slice(currentGeometry, plane)
        if (!result.wasSliced || result.triangleCount < 8) {
            return false
        }
        undoStack.add(currentGeometry)
        userCutPlanes.add(plane)
        currentGeometry = result.geometry
        gemMesh.geometry = currentGeometry
        cutsApplied++
        recomputeOptics()
        return true
    }

    /** Slices a flat top table facet off the crystal. */
    fun cutTableFacet(): Boolean = applyPlaneCut(Vector3(0f, 1f, 0f), 0.42f)

    /** Cuts an 8-facet crown ring at the ideal ~34.5° diamond crown angle. */
    fun cutCrownBezelRing(): Int {
        var count = 0
        val tiltRad = 34.5f * PI.toFloat() / 180f
        val ny = cos(tiltRad)
        val nr = sin(tiltRad)
        for (i in 0 until 8) {
            val a = (i.toFloat() / 8f) * (2f * PI.toFloat())
            if (applyPlaneCut(Vector3(cos(a) * nr, ny, sin(a) * nr), 0.72f)) count++
        }
        return count
    }

    /** Cuts an 8-facet steep pavilion cone at the ideal ~40.75° TIR angle. */
    fun cutPavilionCone(): Int {
        var count = 0
        val tiltRad = 40.75f * PI.toFloat() / 180f
        val ny = -sin(tiltRad)
        val nr = cos(tiltRad)
        for (i in 0 until 8) {
            val a = ((i + 0.5f) / 8f) * (2f * PI.toFloat())
            if (applyPlaneCut(Vector3(cos(a) * nr, ny, sin(a) * nr), 0.64f)) count++
        }
        return count
    }

    /** Interactive angled slice from user-controlled azimuth & elevation angles (degrees) + depth. */
    fun cutAtAngles(azimuthDeg: Float, elevationDeg: Float, depth: Float): Boolean {
        val az = azimuthDeg * PI.toFloat() / 180f
        val el = elevationDeg * PI.toFloat() / 180f
        val n = Vector3(cos(el) * cos(az), sin(el), cos(el) * sin(az)).normalize()
        return applyPlaneCut(n, depth.coerceIn(0.28f, 0.95f))
    }

    fun undoCut(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        if (userCutPlanes.isNotEmpty()) userCutPlanes.removeAt(userCutPlanes.lastIndex)
        currentGeometry = prev
        gemMesh.geometry = currentGeometry
        cutsApplied = (cutsApplied - 1).coerceAtLeast(0)
        recomputeOptics()
        return true
    }

    fun resetRoughCrystal() {
        undoStack.clear()
        userCutPlanes.clear()
        currentGeometry = OpticalGeometries.roughCrystal()
        gemMesh.geometry = currentGeometry
        cutsApplied = 0
        recomputeOptics()
    }

    private fun buildRoughCrystalPlanes(): List<Plane> {
        val planes = mutableListOf<Plane>()
        val golden = 2.3999632f
        val count = 18
        for (i in 0 until count) {
            val y = 1f - (i.toFloat() / (count - 1)) * 2f
            val r = kotlin.math.sqrt((1f - y * y).coerceAtLeast(0f))
            val theta = golden * i
            val nx = cos(theta) * r
            val nz = sin(theta) * r
            val dist = 0.96f + 0.12f * sin(i * 2.7f)
            planes.add(Plane(Vector3(nx, y, nz).normalize(), -dist))
        }
        return planes
    }

    private fun recomputeOptics() {
        // As facets are polished onto the rough stone, evaluate with diamond optical medium
        val effectiveMedium = if (cutsApplied == 0) OpticalMedium.ROUGH_CRYSTAL else OpticalMedium.DIAMOND
        metrics = OpticalRayTracer.evaluateGemOptics(currentGeometry, effectiveMedium, gridResolution = 5)
        updateMaterialFromOptics()
    }

    private fun updateMaterialFromOptics() {
        // Blend from dull cloudy rough crystal (0 cuts) -> blazing awake diamond as cuts + TIR wake up
        val polishProgress = (cutsApplied / 10f).coerceIn(0f, 1f)
        val wake = (polishProgress * 0.45f + metrics.overallWakefulness * 0.55f).coerceIn(0f, 1f)

        gemMaterial.roughness = 0.44f - 0.42f * wake
        gemMaterial.ior = 1.48f + (2.417f - 1.48f) * wake
        gemMaterial.transmission = 0.48f + 0.49f * wake
        gemMaterial.dispersion = 0.06f + 0.90f * wake
        gemMaterial.clearcoat = 0.15f + 0.85f * wake
        gemMaterial.internalBrilliance = (wake * 1.15f).coerceIn(0f, 1.2f)
        gemMaterial.color = Color(
            0.84f + 0.14f * wake,
            0.87f + 0.12f * wake,
            0.90f + 0.10f * wake
        )
        gemMaterial.needsUpdate = true
    }

    override fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean) {
        if (shiftKey) {
            // Shift+drag slices a custom facet aligned to the drag direction!
            val az = (orbitYaw + dx * 6f) * 180f / PI.toFloat()
            val el = (25f - dy * 140f).coerceIn(-65f, 75f)
            cutAtAngles(az, el, 0.70f)
        } else {
            orbitYaw += dx * 3.4f
            orbitPitch = (orbitPitch + dy * 2.2f).coerceIn(-1.1f, 1.25f)
        }
    }

    override fun update(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        if (autoSpin) {
            gemMesh.rotation.y += dt * 0.45f
        }
        val dist = 3.5f
        camera.position.set(
            cos(orbitPitch) * sin(orbitYaw) * dist,
            sin(orbitPitch) * dist,
            cos(orbitPitch) * cos(orbitYaw) * dist
        )
        camera.lookAt(Vector3.ZERO)
        scene.userData["keyLightDirection"] = Vector3(0.52f, 0.76f, 0.39f).normalize()
    }

    override fun statusSummary(): String {
        val tirPct = (metrics.tirRatio * 100f).roundToInt()
        val brillPct = (metrics.brillianceScore * 100f).roundToInt()
        val firePct = (metrics.spectralFireScore * 100f).roundToInt()
        val wakePct = (metrics.overallWakefulness * 100f).roundToInt()
        return "Cuts: $cutsApplied • TIR: $tirPct% • Brilliance: $brillPct% • Fire: $firePct% • Wake: $wakePct%"
    }
}
