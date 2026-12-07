package io.materia.examples.optics

import io.materia.camera.PerspectiveCamera
import io.materia.core.math.Color
import io.materia.core.math.Vector2
import io.materia.core.math.Vector3
import io.materia.core.scene.Background
import io.materia.core.scene.Mesh
import io.materia.core.scene.Scene
import io.materia.geometry.primitives.BoxGeometry
import io.materia.geometry.primitives.CylinderGeometry
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.geometry.primitives.PlaneGeometry
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.material.Blending
import io.materia.material.MeshBasicMaterial
import io.materia.material.MeshPhysicalMaterial
import io.materia.material.MeshStandardMaterial
import io.materia.optics.OpticalBeamSolver
import io.materia.optics.OpticalBenchSolution
import io.materia.optics.OpticalElement
import io.materia.optics.OpticalElementKind
import io.materia.optics.OpticalTarget
import io.materia.optics.SpectralBand
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class OpticalPuzzleLevel(
    val index: Int,
    val name: String,
    val emitterOrigin: Vector2,
    val emitterDirection: Vector2,
    val elements: List<OpticalElement>,
    val targets: List<OpticalTarget>
)

/**
 * Demo 3: Optical Puzzle
 *
 * A tactile, minimalist puzzle where a white beam enters the room and the player micro-rotates
 * mirrors, splitters, and dispersive diamonds to refract specific wavelengths (Red, Green, Blue,
 * or Full Spectrum) into targets. Locking beams in smoothly illuminates the room.
 */
class OpticalPuzzleDemo : OpticsDemo {
    override val id: OpticsDemoId = OpticsDemoId.OPTICAL_PUZZLE

    override val scene: Scene = Scene().apply {
        background = Background.Color(Color(0.07f, 0.08f, 0.11f))
        userData[ProceduralEnvironmentPreset.SCENE_USER_DATA_KEY] = ProceduralEnvironmentPreset.NEON_STREET
    }

    override val camera: PerspectiveCamera = PerspectiveCamera(
        fov = 42f,
        aspect = 16f / 9f,
        near = 0.1f,
        far = 60f
    ).apply {
        position.set(0f, 11.2f, 6.8f)
        lookAt(Vector3(0f, 0f, 0.2f))
    }

    val levels: List<OpticalPuzzleLevel> = listOf(
        OpticalPuzzleLevel(
            index = 0,
            name = "1 · First Refraction",
            emitterOrigin = Vector2(-5.4f, 0f),
            emitterDirection = Vector2(1f, 0f),
            elements = listOf(
                OpticalElement("m1", OpticalElementKind.MIRROR, Vector2(-1.6f, 0f), angleRad = 0.58f),
                OpticalElement("d1", OpticalElementKind.DISPERSIVE_DIAMOND, Vector2(-1.6f, -2.2f), angleRad = 0.15f)
            ),
            targets = listOf(
                OpticalTarget("t-red", Vector2(2.6f, -3.5f), radius = 0.52f, requiredBand = SpectralBand.RED),
                OpticalTarget("t-blue", Vector2(2.8f, -1.2f), radius = 0.52f, requiredBand = SpectralBand.BLUE)
            )
        ),
        OpticalPuzzleLevel(
            index = 1,
            name = "2 · Chromatic Trio",
            emitterOrigin = Vector2(-5.6f, 0f),
            emitterDirection = Vector2(1f, 0f),
            elements = listOf(
                OpticalElement("d1", OpticalElementKind.DISPERSIVE_DIAMOND, Vector2(-1.2f, 0f), angleRad = 0.10f),
                OpticalElement("m-red", OpticalElementKind.MIRROR, Vector2(2.2f, -1.1f), angleRad = 0.45f),
                OpticalElement("m-blue", OpticalElementKind.MIRROR, Vector2(2.2f, 1.1f), angleRad = -0.45f)
            ),
            targets = listOf(
                OpticalTarget("t-red", Vector2(4.4f, -2.8f), radius = 0.55f, requiredBand = SpectralBand.RED),
                OpticalTarget("t-green", Vector2(4.8f, 0.0f), radius = 0.55f, requiredBand = SpectralBand.GREEN),
                OpticalTarget("t-blue", Vector2(4.4f, 2.8f), radius = 0.55f, requiredBand = SpectralBand.BLUE)
            )
        ),
        OpticalPuzzleLevel(
            index = 2,
            name = "3 · Splitter Chamber",
            emitterOrigin = Vector2(-5.5f, 0.8f),
            emitterDirection = Vector2(1f, 0f),
            elements = listOf(
                OpticalElement("s1", OpticalElementKind.SPLITTER, Vector2(-1.8f, 0.8f), angleRad = 0.72f),
                OpticalElement("d1", OpticalElementKind.DISPERSIVE_DIAMOND, Vector2(1.5f, 0.8f), angleRad = 0.08f)
            ),
            targets = listOf(
                OpticalTarget("t-white", Vector2(-1.8f, -3.0f), radius = 0.56f, requiredBand = SpectralBand.WHITE),
                OpticalTarget("t-red", Vector2(4.8f, -0.3f), radius = 0.54f, requiredBand = SpectralBand.RED),
                OpticalTarget("t-blue", Vector2(4.8f, 1.9f), radius = 0.54f, requiredBand = SpectralBand.BLUE)
            )
        )
    )

    var currentLevelIndex: Int = 0
        private set

    private val activeElements = mutableListOf<OpticalElement>()
    private val activeTargets = mutableListOf<OpticalTarget>()
    var selectedElementId: String? = null
        private set

    var solution: OpticalBenchSolution = OpticalBenchSolution(emptyList(), emptySet(), 0)
        private set

    var roomLuminance: Float = 0f
        private set

    fun activeTargetsList(): List<OpticalTarget> = activeTargets

    private val floorMaterial = MeshStandardMaterial(
        color = Color(0.14f, 0.16f, 0.21f),
        metalness = 0.1f,
        roughness = 0.85f
    )
    private val floorMesh = Mesh(PlaneGeometry(15f, 11f), floorMaterial).apply {
        name = "puzzle-floor"
        rotation.x = (-PI / 2.0).toFloat()
        position.y = -0.02f
    }

    private val dynamicMeshes = mutableListOf<Mesh>()
    private val beamMeshes = mutableListOf<Mesh>()
    private val elementMeshes = mutableMapOf<String, Mesh>()
    private val targetMeshes = mutableMapOf<String, Pair<Mesh, MeshPhysicalMaterial>>()

    init {
        scene.add(floorMesh)
        loadLevel(0)
    }

    fun loadLevel(index: Int) {
        val clamped = index.coerceIn(0, levels.lastIndex)
        currentLevelIndex = clamped
        val lvl = levels[clamped]

        for (m in dynamicMeshes) scene.remove(m)
        dynamicMeshes.clear()
        elementMeshes.clear()
        targetMeshes.clear()
        clearBeams()

        activeElements.clear()
        activeTargets.clear()
        for (e in lvl.elements) activeElements.add(e.copy())
        for (t in lvl.targets) activeTargets.add(t.copy())
        selectedElementId = activeElements.firstOrNull()?.id

        // Emitter housing
        val emitterMesh = Mesh(
            BoxGeometry(0.65f, 0.55f, 0.65f),
            MeshPhysicalMaterial(color = Color(0.92f, 0.93f, 0.96f), metalness = 0.5f, roughness = 0.25f)
        ).apply {
            position.set(lvl.emitterOrigin.x, 0.35f, lvl.emitterOrigin.y)
        }
        scene.add(emitterMesh)
        dynamicMeshes.add(emitterMesh)

        // Optical elements
        for (el in activeElements) {
            val mesh = when (el.kind) {
                OpticalElementKind.MIRROR -> Mesh(
                    BoxGeometry(el.halfLength * 2f, 0.72f, 0.14f),
                    MeshPhysicalMaterial.mercury(color = Color(0.90f, 0.95f, 1.0f), roughness = 0.04f)
                )
                OpticalElementKind.SPLITTER -> Mesh(
                    BoxGeometry(el.halfLength * 2f, 0.72f, 0.12f),
                    MeshPhysicalMaterial.crystalGlass(
                        color = Color(0.75f, 0.92f, 1.0f),
                        ior = 1.52f,
                        dispersion = 0.2f
                    )
                )
                OpticalElementKind.DISPERSIVE_DIAMOND -> Mesh(
                    OpticalGeometries.brilliantDiamond(radius = 0.68f, facets = 12),
                    MeshPhysicalMaterial.diamond(dispersion = 0.95f, internalBrilliance = 0.9f)
                )
            }
            mesh.position.set(el.position.x, 0.42f, el.position.y)
            mesh.rotation.y = -el.angleRad
            scene.add(mesh)
            dynamicMeshes.add(mesh)
            elementMeshes[el.id] = mesh
        }

        // Wavelength targets
        for (target in activeTargets) {
            val mat = MeshPhysicalMaterial(
                color = target.requiredBand.color.clone(),
                emissive = target.requiredBand.color.clone(),
                emissiveIntensity = 0.22f,
                metalness = 0.1f,
                roughness = 0.18f,
                clearcoat = 1f,
                transmission = 0.55f,
                ior = 1.8f,
                transparent = true,
                opacity = 0.92f
            )
            val mesh = Mesh(CylinderGeometry(target.radius, target.radius * 1.08f, 0.48f, 20), mat).apply {
                position.set(target.position.x, 0.26f, target.position.y)
            }
            scene.add(mesh)
            dynamicMeshes.add(mesh)
            targetMeshes[target.id] = mesh to mat
        }

        solveAndRebuildBeams()
    }

    fun selectElement(id: String?) {
        selectedElementId = if (id != null && activeElements.any { it.id == id }) id else null
    }

    fun selectedElement(): OpticalElement? = activeElements.firstOrNull { it.id == selectedElementId }

    fun elements(): List<OpticalElement> = activeElements

    /** Micro-adjusts the currently selected optical element by [deltaDegrees]. */
    fun rotateSelectedDegrees(deltaDegrees: Float) {
        val el = selectedElement() ?: return
        el.angleRad += deltaDegrees * PI.toFloat() / 180f
        elementMeshes[el.id]?.rotation?.y = -el.angleRad
        solveAndRebuildBeams()
    }

    fun setSelectedAngleDegrees(degrees: Float) {
        val el = selectedElement() ?: return
        el.angleRad = degrees * PI.toFloat() / 180f
        elementMeshes[el.id]?.rotation?.y = -el.angleRad
        solveAndRebuildBeams()
    }

    fun solveAndRebuildBeams() {
        val lvl = levels[currentLevelIndex]
        solution = OpticalBeamSolver.solve(
            emitterOrigin = lvl.emitterOrigin,
            emitterDirection = lvl.emitterDirection,
            emitterBand = SpectralBand.WHITE,
            elements = activeElements,
            targets = activeTargets,
            arenaHalfExtent = 7.2f
        )

        // Update target glow states
        for (target in activeTargets) {
            val (_, mat) = targetMeshes[target.id] ?: continue
            val isLit = target.id in solution.litTargetIds
            mat.emissiveIntensity = if (isLit) 1.65f else 0.18f
            mat.internalBrilliance = if (isLit) 1.15f else 0.15f
            mat.needsUpdate = true
        }

        // Rebuild glowing 3D laser beam ribbons
        clearBeams()
        for (seg in solution.segments) {
            val dx = seg.end.x - seg.start.x
            val dz = seg.end.y - seg.start.y
            val len = sqrt(dx * dx + dz * dz)
            if (len < 0.04f) continue
            val midX = (seg.start.x + seg.end.x) * 0.5f
            val midZ = (seg.start.y + seg.end.y) * 0.5f
            val angle = atan2(dz, dx)

            val coreMat = MeshBasicMaterial().apply {
                color = seg.band.color.clone()
                transparent = true
                opacity = (0.78f * seg.intensity).coerceIn(0.35f, 1f)
                blending = Blending.AdditiveBlending
            }
            val beamMesh = Mesh(BoxGeometry(len, 0.07f, 0.11f), coreMat).apply {
                position.set(midX, 0.36f, midZ)
                rotation.y = -angle
            }
            scene.add(beamMesh)
            beamMeshes.add(beamMesh)
        }
    }

    private fun clearBeams() {
        for (m in beamMeshes) scene.remove(m)
        beamMeshes.clear()
    }

    override fun onPointerClick(ndcX: Float, ndcY: Float) {
        val wx = ndcX * 6.5f
        val wz = -ndcY * 4.6f
        var best: OpticalElement? = null
        var bestDist = 1.6f
        for (el in activeElements) {
            val dx = el.position.x - wx
            val dz = el.position.y - wz
            val d = sqrt(dx * dx + dz * dz)
            if (d < bestDist) {
                bestDist = d
                best = el
            }
        }
        if (best != null) selectedElementId = best.id
    }

    override fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean) {
        val sensitivity = if (shiftKey) 14f else 68f
        rotateSelectedDegrees((dx - dy * 0.4f) * sensitivity)
    }

    override fun update(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        val targetLum = solution.lockRatio
        roomLuminance += (targetLum - roomLuminance) * (dt * 4.5f).coerceAtMost(1f)

        // Room lights up warmly as targets lock in!
        val bgR = 0.06f + 0.24f * roomLuminance
        val bgG = 0.07f + 0.25f * roomLuminance
        val bgB = 0.11f + 0.27f * roomLuminance
        scene.background = Background.Color(Color(bgR, bgG, bgB))
        floorMaterial.color = Color(
            0.13f + 0.32f * roomLuminance,
            0.15f + 0.33f * roomLuminance,
            0.20f + 0.35f * roomLuminance
        )
        scene.userData["keyLightDirection"] = Vector3(0.2f, 0.92f, 0.34f).normalize()
        scene.userData["keyLightColor"] = Color(
            0.75f + 0.25f * roomLuminance,
            0.80f + 0.20f * roomLuminance,
            0.92f + 0.08f * roomLuminance
        )
    }

    override fun statusSummary(): String {
        val lvl = levels[currentLevelIndex]
        val sel = selectedElement()
        val angleDeg = sel?.let { (it.angleRad * 180f / PI.toFloat()).roundToInt() } ?: 0
        val solvedTag = if (solution.isSolved) " ★ ROOM LIT!" else ""
        return "${lvl.name} • Targets ${solution.litTargetIds.size}/${solution.totalTargets}$solvedTag • Selected ${sel?.id ?: "-"} ($angleDeg°)"
    }
}
