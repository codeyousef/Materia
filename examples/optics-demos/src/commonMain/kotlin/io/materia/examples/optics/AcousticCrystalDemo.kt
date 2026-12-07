package io.materia.examples.optics

import io.materia.audio.CrystalChimeCue
import io.materia.audio.HarmonicChimeSynth
import io.materia.audio.HarmonicScale
import io.materia.audio.OpticalGlintEvent
import io.materia.camera.PerspectiveCamera
import io.materia.core.math.Color
import io.materia.core.math.Vector3
import io.materia.core.scene.Background
import io.materia.core.scene.Mesh
import io.materia.core.scene.Scene
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.material.MeshPhysicalMaterial
import io.materia.optics.OpticalMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

data class ShardRenderState(
    val x: Float,
    val y: Float,
    val z: Float,
    val rotY: Float,
    val flash: Float,
    val wavelengthNm: Float
)

private data class FloatingFacetShard(
    val facetId: Int,
    val mesh: Mesh,
    val material: MeshPhysicalMaterial,
    val basePosition: Vector3,
    val facetNormal: Vector3,
    val wavelengthNm: Float,
    val phaseOffset: Float,
    var flashEnergy: Float = 0f,
    var prevGlint: Float = 0f
)

/**
 * Demo 4: Acoustic Crystal Toy
 *
 * A floating cluster of crystal facets suspended in light. Moving a cursor or tilting a phone
 * shifts the light vector across the facets; every glint, internal bounce, or rainbow flare
 * visually illuminates the facet and fires a harmonic glass-harp / crystal-bell chime via
 * [HarmonicChimeSynth].
 */
class AcousticCrystalDemo(
    var onChimeCue: ((CrystalChimeCue) -> Unit)? = null
) : OpticsDemo {
    override val id: OpticsDemoId = OpticsDemoId.ACOUSTIC_CRYSTAL

    override val scene: Scene = Scene().apply {
        background = Background.Color(Color(0.90f, 0.92f, 0.95f))
        userData[ProceduralEnvironmentPreset.SCENE_USER_DATA_KEY] = ProceduralEnvironmentPreset.SUNLIT_WINDOW
    }

    override val camera: PerspectiveCamera = PerspectiveCamera(
        fov = 44f,
        aspect = 16f / 9f,
        near = 0.1f,
        far = 50f
    ).apply {
        position.set(0f, 0.4f, 6.2f)
        lookAt(Vector3.ZERO)
    }

    val synth = HarmonicChimeSynth(
        scale = HarmonicScale.CRYSTAL_LYDIAN,
        baseFrequencyHz = 329.63f,
        cooldownSeconds = 0.22f,
        maxVoicesPerSecond = 14
    )

    var audioEnabled: Boolean = true
    var autoBreeze: Boolean = true
    var lightCursorX: Float = 0.2f
        private set
    var lightCursorY: Float = 0.25f
        private set

    var lastTriggeredNoteHz: Float = 0f
        private set
    var totalChimesTriggered: Int = 0
        private set

    private val shards = mutableListOf<FloatingFacetShard>()
    private var elapsedSeconds = 0f

    init {
        buildConstellation()
    }

    private fun buildConstellation() {
        val count = 14
        val goldenAngle = 2.3999632f
        for (i in 0 until count) {
            val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
            val radius = 0.65f + 1.85f * kotlin.math.sqrt(frac)
            val angle = i * goldenAngle
            val x = cos(angle) * radius * 1.15f
            val y = sin(angle) * radius * 0.72f
            val z = sin(i * 1.7f) * 0.85f

            val wavelength = 430f + frac * 225f
            val spectralTint = OpticalMath.wavelengthToColor(wavelength)
            val baseCol = Color(
                0.86f + spectralTint.r * 0.14f,
                0.88f + spectralTint.g * 0.12f,
                0.92f + spectralTint.b * 0.08f
            )

            val mat = MeshPhysicalMaterial.crystalGlass(
                color = baseCol,
                ior = 1.78f + frac * 0.55f,
                dispersion = 0.72f + frac * 0.28f,
                roughness = 0.03f
            ).apply {
                iridescence = 0.45f
                internalBrilliance = 0.55f
                flatShading = true
            }

            val geom = OpticalGeometries.crystalShard(
                radius = 0.22f + (i % 3) * 0.05f,
                height = 0.78f + (i % 4) * 0.16f
            )
            val mesh = Mesh(geom, mat).apply {
                name = "crystal-shard-$i"
                position.set(x, y, z)
                rotation.set(
                    sin(i * 1.3f) * 0.55f,
                    angle,
                    cos(i * 0.9f) * 0.45f
                )
            }
            scene.add(mesh)

            // Distinct facet normal distributed over the hemisphere facing the viewer
            val normal = Vector3(
                cos(angle) * 0.62f,
                sin(angle) * 0.55f,
                0.68f + 0.22f * cos(i * 1.1f)
            ).normalize()

            shards.add(
                FloatingFacetShard(
                    facetId = i,
                    mesh = mesh,
                    material = mat,
                    basePosition = Vector3(x, y, z),
                    facetNormal = normal,
                    wavelengthNm = wavelength,
                    phaseOffset = i * 0.63f
                )
            )
        }
    }

    fun setScale(scale: HarmonicScale) {
        synth.scale = scale
    }

    /** Updates light angle from mouse/pointer normalized coordinates [-1..1]. */
    override fun onPointerMove(ndcX: Float, ndcY: Float) {
        lightCursorX = ndcX.coerceIn(-1f, 1f)
        lightCursorY = ndcY.coerceIn(-1f, 1f)
    }

    /** Updates light angle from mobile DeviceOrientation tilt (beta/gamma in degrees). */
    fun onDeviceTilt(gammaDeg: Float, betaDeg: Float) {
        lightCursorX = (gammaDeg / 45f).coerceIn(-1f, 1f)
        lightCursorY = ((betaDeg - 35f) / 45f).coerceIn(-1f, 1f)
    }

    override fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean) {
        lightCursorX = (lightCursorX + dx * 2.2f).coerceIn(-1f, 1f)
        lightCursorY = (lightCursorY - dy * 2.2f).coerceIn(-1f, 1f)
    }

    fun currentLightDirection(): Vector3 {
        val driftX = if (autoBreeze) sin(elapsedSeconds * 0.65f) * 0.18f else 0f
        val driftY = if (autoBreeze) cos(elapsedSeconds * 0.48f) * 0.14f else 0f
        return Vector3(
            (lightCursorX + driftX) * 1.25f,
            (lightCursorY + driftY) * 1.1f + 0.25f,
            1.0f
        ).normalize()
    }

    override fun update(deltaSeconds: Float) {
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        elapsedSeconds += dt

        val lightDir = currentLightDirection()
        scene.userData["keyLightDirection"] = lightDir
        scene.userData["keyLightColor"] = Color(1.0f, 0.97f, 0.94f)

        val viewDir = Vector3(0f, 0.08f, 1f).normalize()

        for (shard in shards) {
            // Gentle weightless levitation
            val bob = sin(elapsedSeconds * 1.2f + shard.phaseOffset) * 0.09f
            shard.mesh.position.set(
                shard.basePosition.x,
                shard.basePosition.y + bob,
                shard.basePosition.z
            )
            shard.mesh.rotation.y += dt * (0.22f + (shard.facetId % 3) * 0.08f)

            // Rotate facet normal gently with the shard's sway
            val sway = sin(elapsedSeconds * 0.8f + shard.phaseOffset) * 0.18f
            val n = Vector3(
                shard.facetNormal.x * cos(sway) - shard.facetNormal.z * sin(sway),
                shard.facetNormal.y,
                shard.facetNormal.x * sin(sway) + shard.facetNormal.z * cos(sway)
            ).normalize()

            // Specular glint & internal bounce alignment
            val halfVec = Vector3(lightDir.x + viewDir.x, lightDir.y + viewDir.y, lightDir.z + viewDir.z).normalize()
            val glint = max(0f, n.dot(halfVec)).toDouble().pow(10.0).toFloat()

            // Rising-edge glint detection triggers harmonic crystal chimes
            if (glint > 0.34f && shard.prevGlint <= 0.34f) {
                val bounces = if (glint > 0.65f) 3 else 1
                val cue = synth.triggerIfReady(
                    OpticalGlintEvent(
                        facetId = shard.facetId,
                        intensity = glint,
                        wavelengthNm = shard.wavelengthNm,
                        bounceCount = bounces,
                        panX = (shard.basePosition.x / 2.6f).coerceIn(-1f, 1f)
                    ),
                    nowSeconds = elapsedSeconds
                )
                if (cue != null) {
                    shard.flashEnergy = 1.0f
                    lastTriggeredNoteHz = cue.frequencyHz
                    totalChimesTriggered++
                    if (audioEnabled) {
                        onChimeCue?.invoke(cue)
                    }
                }
            }
            shard.prevGlint = glint
            shard.flashEnergy = max(0f, shard.flashEnergy - dt * 2.2f)

            val glowCol = OpticalMath.wavelengthToColor(shard.wavelengthNm)
            shard.material.emissive = glowCol
            shard.material.emissiveIntensity = shard.flashEnergy * 1.45f
            shard.material.internalBrilliance = 0.45f + shard.flashEnergy * 1.05f
        }
    }

    fun shardSnapshots(): List<ShardRenderState> = shards.map { s ->
        ShardRenderState(
            x = s.mesh.position.x,
            y = s.mesh.position.y,
            z = s.mesh.position.z,
            rotY = s.mesh.rotation.y,
            flash = s.flashEnergy,
            wavelengthNm = s.wavelengthNm
        )
    }

    override fun statusSummary(): String {
        val noteStr = if (lastTriggeredNoteHz > 0f) "${lastTriggeredNoteHz.roundToInt()} Hz" else "sweep light"
        val audioState = if (audioEnabled) "Audio ON" else "Muted"
        return "${synth.scale.name.replace('_', ' ')} • Chimes: $totalChimesTriggered ($noteStr) • $audioState"
    }
}
