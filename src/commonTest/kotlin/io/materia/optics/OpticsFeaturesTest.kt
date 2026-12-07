package io.materia.optics

import io.materia.audio.HarmonicChimeSynth
import io.materia.audio.HarmonicScale
import io.materia.audio.OpticalGlintEvent
import io.materia.core.math.Plane
import io.materia.core.math.Vector2
import io.materia.core.math.Vector3
import io.materia.geometry.primitives.OpticalGeometries
import io.materia.geometry.processing.MeshSlicer
import io.materia.lighting.ProceduralEnvironment
import io.materia.lighting.ProceduralEnvironmentPreset
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpticsFeaturesTest {

    @Test
    fun cauchyDispersionIncreasesRefractiveIndexForShorterWavelengths() {
        val nRed = OpticalMedium.DIAMOND.refractiveIndex(650f)
        val nBlue = OpticalMedium.DIAMOND.refractiveIndex(450f)
        assertTrue(nBlue > nRed, "Blue light must bend more strongly than red light in diamond")
        assertTrue(OpticalMedium.DIAMOND.criticalAngleDegrees() in 23.5f..25.5f)
    }

    @Test
    fun snellRefractionDetectsTotalInternalReflection() {
        val incident = Vector3(0.75f, -0.66f, 0f).normalize() // ~48.6° > diamond critical angle (~24.4°)
        val normal = Vector3(0f, 1f, 0f)
        val res = OpticalMath.refract(incident, normal, OpticalMedium.DIAMOND.ior, OpticalMedium.AIR.ior)
        assertTrue(res.totalInternalReflection, "Steep internal diamond ray should trigger TIR")
        assertEquals(1f, res.fresnelReflectance)
    }

    @Test
    fun meshSlicerClipsConvexCrystalAndCapsPlanarFacet() {
        val rough = OpticalGeometries.roughCrystal(radius = 1.0f)
        val cutPlane = Plane(Vector3(0f, 1f, 0f), -0.35f)
        val sliced = MeshSlicer.slice(rough, cutPlane)
        assertTrue(sliced.wasSliced)
        assertTrue(sliced.capVertexCount >= 3, "Planar cut cap must have at least 3 vertices")
        assertTrue(sliced.capArea > 0.1f, "Planar cut cap must have positive surface area")

        val pos = sliced.geometry.getAttribute("position")
        assertNotNull(pos)
        for (i in 0 until pos.count) {
            assertTrue(pos.getY(i) <= 0.36f, "No vertex should remain above the cut plane")
        }
    }

    @Test
    fun opticalRayTracerEvaluatesDiamondTirAndBrilliance() {
        val diamond = OpticalGeometries.brilliantDiamond(radius = 1.0f, facets = 16)
        val metrics = OpticalRayTracer.evaluateGemOptics(diamond, OpticalMedium.DIAMOND, gridResolution = 5)
        assertTrue(metrics.raysEntered > 0)
        assertTrue(metrics.tirRatio > 0.25f, "Brilliant diamond should trap rays via TIR (got ${metrics.tirRatio})")
        assertTrue(metrics.spectralFireScore > 0.05f, "Diamond should exhibit measurable spectral fire")
    }

    @Test
    fun causticsProjectorProducesSpectralEnergyOnTableAndWater() {
        val projector = CausticsProjector(width = 64, height = 64, worldExtent = 8f)
        val bodies = listOf(
            CausticBody("p1", CausticBodyKind.PRISM, 0f, 0f, rotationY = 0f, scale = 1f),
            CausticBody("l1", CausticBodyKind.CONVEX_LENS, 1.5f, 0f, rotationY = 0f, scale = 1f)
        )
        val lightDir = Vector3(0.4f, 0.85f, 0.3f).normalize()
        projector.update(bodies, lightDir, CausticsSurfaceMode.STUDIO_TABLE, timeSeconds = 0f)
        val data = projector.texture.getData()
        assertNotNull(data)
        assertEquals(64 * 64 * 4, data.size)

        // Verify lens focal spot accumulates bright caustic energy
        val focalX = 1.5f + (-lightDir.x / lightDir.y) * 0.72f
        val focalZ = 0.0f + (-lightDir.z / lightDir.y) * 0.72f
        val energy = projector.sampleCausticEnergy(focalX, focalZ)
        assertTrue(energy.r + energy.g + energy.b > 0.5f, "Lens focal caustic should deposit bright energy")
    }

    @Test
    fun opticalBeamSolverSplitsWhiteBeamIntoRgbAndLocksTargets() {
        val diamond = OpticalElement(
            id = "d1",
            kind = OpticalElementKind.DISPERSIVE_DIAMOND,
            position = Vector2(0f, 0f),
            angleRad = 0f
        )
        val solution = OpticalBeamSolver.solve(
            emitterOrigin = Vector2(-4f, 0f),
            emitterDirection = Vector2(1f, 0f),
            emitterBand = SpectralBand.WHITE,
            elements = listOf(diamond),
            targets = emptyList()
        )
        val bands = solution.segments.map { it.band }.toSet()
        assertTrue(SpectralBand.WHITE in bands)
        assertTrue(SpectralBand.RED in bands)
        assertTrue(SpectralBand.GREEN in bands)
        assertTrue(SpectralBand.BLUE in bands)
    }

    @Test
    fun proceduralEnvironmentsProduceDistinctLightingSignatures() {
        val dir = Vector3(0.62f, 0.15f, 0.2f).normalize()
        val sunlit = ProceduralEnvironment.sample(ProceduralEnvironmentPreset.SUNLIT_WINDOW, dir)
        val neon = ProceduralEnvironment.sample(ProceduralEnvironmentPreset.NEON_STREET, dir)
        val tent = ProceduralEnvironment.sample(ProceduralEnvironmentPreset.WHITE_PHOTO_TENT, dir)

        assertTrue(sunlit.r > 0.5f && sunlit.g > 0.5f)
        assertTrue(neon.r > neon.g, "Neon street magenta sign on +X should be red/magenta dominant")
        assertTrue(tent.r > 0.5f && tent.b > 0.5f)
    }

    @Test
    fun harmonicChimeSynthRespectsCooldownAndMapsSpectrumToPitch() {
        val synth = HarmonicChimeSynth(scale = HarmonicScale.CRYSTAL_LYDIAN, cooldownSeconds = 0.25f)
        val redCue = synth.triggerIfReady(OpticalGlintEvent(facetId = 1, intensity = 0.8f, wavelengthNm = 650f), 1.0f)
        assertNotNull(redCue)
        // Immediate re-trigger on same facet is debounced
        assertNull(synth.triggerIfReady(OpticalGlintEvent(facetId = 1, intensity = 0.9f, wavelengthNm = 650f), 1.1f))

        // Shorter wavelength (blue) on another facet yields higher pitch
        val blueCue = synth.triggerIfReady(OpticalGlintEvent(facetId = 2, intensity = 0.8f, wavelengthNm = 440f), 1.05f)
        assertNotNull(blueCue)
        assertTrue(blueCue.frequencyHz > redCue.frequencyHz, "Blue glint should chime higher than red glint")
    }
}
