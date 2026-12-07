package io.materia.examples.optics

import io.materia.audio.CrystalChimeCue
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.optics.CausticBodyKind
import io.materia.optics.CausticsSurfaceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpticsDemosTest {

    @Test
    fun sunlitCausticsDemoDropsManipulatesAndSwitchesSurface() {
        val demo = SunlitCausticsDemo()
        val initialCount = demo.bodies.size
        assertTrue(initialCount >= 3)

        val added = demo.dropBody(CausticBodyKind.PRISM, 0.5f, 0.5f)
        assertEquals(initialCount + 1, demo.bodies.size)
        demo.selectBody(added.id)
        demo.rotateSelected(0.5f)
        demo.setSelectedScale(1.4f)
        demo.setSurfaceMode(CausticsSurfaceMode.SHALLOW_WATER)
        demo.update(0.016f)
        assertTrue(demo.statusSummary().contains("Shallow Water"))
    }

    @Test
    fun liveGemCutterDemoSlicesAndWakesUpCrystal() {
        val demo = LiveGemCutterDemo()
        assertEquals(0, demo.cutsApplied)
        assertTrue(demo.cutTableFacet())
        val crownCuts = demo.cutCrownBezelRing()
        val pavilionCuts = demo.cutPavilionCone()
        assertTrue(crownCuts > 0 && pavilionCuts > 0)
        assertTrue(demo.cutsApplied > 5)
        demo.update(0.016f)
        assertTrue(demo.metrics.raysEntered > 0)

        val beforeUndo = demo.cutsApplied
        assertTrue(demo.undoCut())
        assertEquals(beforeUndo - 1, demo.cutsApplied)
    }

    @Test
    fun opticalPuzzleDemoLoadsAllLevelsAndRotatesElements() {
        val demo = OpticalPuzzleDemo()
        for (lvl in demo.levels.indices) {
            demo.loadLevel(lvl)
            assertTrue(demo.solution.segments.isNotEmpty())
            demo.rotateSelectedDegrees(2.5f)
            demo.update(0.016f)
        }
    }

    @Test
    fun acousticCrystalDemoTriggersChimesWhenSweepingLight() {
        val cues = mutableListOf<CrystalChimeCue>()
        val demo = AcousticCrystalDemo { cues.add(it) }
        demo.autoBreeze = false

        // Sweep light cursor across the crystal cluster
        for (step in 0..40) {
            val t = -1f + (step / 40f) * 2f
            demo.onPointerMove(t, t * 0.5f)
            demo.update(0.05f)
        }
        assertTrue(cues.isNotEmpty(), "Sweeping light across floating facets should trigger harmonic chimes")
    }

    @Test
    fun macroInspectorDemoSwapsSpecimensAndEnvironments() {
        val demo = MacroInspectorDemo()
        for (spec in MacroSpecimen.entries) {
            demo.setSpecimen(spec)
            for (env in listOf(
                ProceduralEnvironmentPreset.SUNLIT_WINDOW,
                ProceduralEnvironmentPreset.NEON_STREET,
                ProceduralEnvironmentPreset.WHITE_PHOTO_TENT
            )) {
                demo.setEnvironment(env)
                demo.onPointerDrag(0.1f, -0.05f, shiftKey = true)
                demo.update(0.016f)
                assertTrue(demo.statusSummary().contains(spec.displayName))
                assertTrue(demo.statusSummary().contains(env.displayName))
            }
        }
    }
}
