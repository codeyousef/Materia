package io.materia.examples.optics

import io.materia.camera.PerspectiveCamera
import io.materia.core.math.Color
import io.materia.core.math.Vector3
import io.materia.core.scene.Background
import io.materia.core.scene.Mesh
import io.materia.core.scene.Scene
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.geometry.primitives.TorusGeometry
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.material.MeshPhysicalMaterial
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Hero specimen options for the Hyper-Tactile Macro Inspector.
 */
enum class MacroSpecimen(val displayName: String) {
    DIAMOND("Brilliant Diamond"),
    MERCURY_PUDDLE("Liquid Mercury"),
    CUT_GLASS_MARBLE("Cut Glass Marble")
}

/**
 * Drag interaction mode for Macro Inspector.
 */
enum class MacroDragMode {
    ORBIT_CAMERA,
    DRAG_LIGHT
}

/**
 * Demo 5: Hyper-Tactile Macro Inspector
 *
 * One ultra-detailed, physically accurate object — a brilliant-cut diamond, a puddle of liquid
 * mercury, or a cut glass marble — suspended in a swappable environment (Sunlit Window, Neon
 * Street, or White Photography Tent). Drag camera and light freely to chase glints and dispersion.
 */
class MacroInspectorDemo : OpticsDemo {
    override val id: OpticsDemoId = OpticsDemoId.MACRO_INSPECTOR

    override val scene: Scene = Scene()

    override val camera: PerspectiveCamera = PerspectiveCamera(
        fov = 36f,
        aspect = 16f / 9f,
        near = 0.1f,
        far = 40f
    )

    var specimen: MacroSpecimen = MacroSpecimen.DIAMOND
        private set

    var environment: ProceduralEnvironmentPreset = ProceduralEnvironmentPreset.SUNLIT_WINDOW
        private set

    var dragMode: MacroDragMode = MacroDragMode.ORBIT_CAMERA

    var cameraYaw: Float = 0.55f
    var cameraPitch: Float = 0.34f
    var cameraDistance: Float = 3.25f

    var lightAzimuth: Float = 0.72f
    var lightElevation: Float = 0.85f

    private var heroMesh: Mesh? = null
    private var innerMarbleSwirl: Mesh? = null
    private var elapsedSeconds = 0f

    init {
        setEnvironment(ProceduralEnvironmentPreset.SUNLIT_WINDOW)
        setSpecimen(MacroSpecimen.DIAMOND)
        updateCameraAndLight()
    }

    fun setSpecimen(next: MacroSpecimen) {
        specimen = next
        heroMesh?.let { scene.remove(it) }
        innerMarbleSwirl?.let { scene.remove(it) }
        innerMarbleSwirl = null

        when (next) {
            MacroSpecimen.DIAMOND -> {
                val mesh = Mesh(
                    OpticalGeometries.brilliantDiamond(radius = 1.05f, facets = 18),
                    MeshPhysicalMaterial.diamond(
                        color = Color(0.98f, 0.99f, 1.0f),
                        dispersion = 0.96f,
                        roughness = 0.015f,
                        internalBrilliance = 1.1f
                    )
                ).apply { name = "macro-diamond" }
                heroMesh = mesh
                scene.add(mesh)
            }

            MacroSpecimen.MERCURY_PUDDLE -> {
                val mesh = Mesh(
                    OpticalGeometries.mercuryPuddle(radius = 1.28f, height = 0.42f, rings = 28, segments = 56),
                    MeshPhysicalMaterial.mercury(
                        color = Color(0.94f, 0.96f, 0.99f),
                        roughness = 0.02f
                    )
                ).apply {
                    name = "macro-mercury"
                    position.y = -0.18f
                }
                heroMesh = mesh
                scene.add(mesh)
            }

            MacroSpecimen.CUT_GLASS_MARBLE -> {
                val outerMarble = Mesh(
                    OpticalGeometries.cutGlassMarble(radius = 1.0f, bands = 12, sectors = 24),
                    MeshPhysicalMaterial.crystalGlass(
                        color = Color(0.95f, 0.98f, 1.0f),
                        ior = 1.58f,
                        dispersion = 0.68f,
                        roughness = 0.025f,
                        thickness = 1.6f
                    ).apply {
                        iridescence = 0.35f
                        internalBrilliance = 0.72f
                        opacity = 0.84f
                    }
                ).apply { name = "macro-marble" }
                val swirlCore = Mesh(
                    TorusGeometry(radius = 0.42f, tube = 0.14f, radialSegments = 16, tubularSegments = 36),
                    MeshPhysicalMaterial(
                        color = Color(0.16f, 0.68f, 0.98f),
                        emissive = Color(0.08f, 0.26f, 0.42f),
                        emissiveIntensity = 0.45f,
                        metalness = 0.15f,
                        roughness = 0.12f,
                        clearcoat = 1f,
                        iridescence = 0.85f
                    )
                ).apply {
                    name = "macro-marble-swirl"
                    rotation.set(0.65f, 0.4f, 0.3f)
                }
                heroMesh = outerMarble
                innerMarbleSwirl = swirlCore
                scene.add(swirlCore)
                scene.add(outerMarble)
            }
        }
    }

    fun setEnvironment(preset: ProceduralEnvironmentPreset) {
        environment = preset
        scene.background = Background.Color(preset.backgroundColor.clone())
        scene.userData[ProceduralEnvironmentPreset.SCENE_USER_DATA_KEY] = preset
        scene.userData["keyLightColor"] = preset.keyLightColor.clone()
    }

    fun setLightAngles(azimuthRad: Float, elevationRad: Float) {
        lightAzimuth = azimuthRad
        lightElevation = elevationRad.coerceIn(-0.4f, 1.48f)
    }

    fun zoom(delta: Float) {
        cameraDistance = (cameraDistance + delta).coerceIn(1.9f, 5.8f)
    }

    override fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean) {
        val draggingLight = shiftKey || dragMode == MacroDragMode.DRAG_LIGHT
        if (draggingLight) {
            setLightAngles(lightAzimuth + dx * 3.8f, lightElevation - dy * 2.2f)
        } else {
            cameraYaw += dx * 3.4f
            cameraPitch = (cameraPitch + dy * 2.4f).coerceIn(-1.15f, 1.32f)
        }
    }

    override fun update(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        elapsedSeconds += dt
        innerMarbleSwirl?.let { swirl ->
            swirl.rotation.y += dt * 0.45f
            swirl.rotation.x += dt * 0.25f
        }
        updateCameraAndLight()
    }

    private fun updateCameraAndLight() {
        camera.position.set(
            cos(cameraPitch) * sin(cameraYaw) * cameraDistance,
            sin(cameraPitch) * cameraDistance,
            cos(cameraPitch) * cos(cameraYaw) * cameraDistance
        )
        camera.lookAt(Vector3.ZERO)

        val cosEl = cos(lightElevation)
        val lightDir = Vector3(
            cos(lightAzimuth) * cosEl,
            sin(lightElevation),
            sin(lightAzimuth) * cosEl
        ).normalize()
        scene.userData["keyLightDirection"] = lightDir
    }

    override fun statusSummary(): String {
        val lAz = ((lightAzimuth * 180f / PI.toFloat()).roundToInt() % 360 + 360) % 360
        val lEl = (lightElevation * 180f / PI.toFloat()).roundToInt()
        val mode = if (dragMode == MacroDragMode.ORBIT_CAMERA) "Drag: Orbit Camera (Shift = Light)" else "Drag: Move Light"
        return "${specimen.displayName} • ${environment.displayName} • Light ${lAz}°/${lEl}° • $mode"
    }
}
