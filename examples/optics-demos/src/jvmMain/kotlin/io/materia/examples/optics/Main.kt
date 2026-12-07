package io.materia.examples.optics

/**
 * Headless JVM entry point that boots and exercises all 5 Materia Optics Demos,
 * printing their live optical simulation status summaries.
 */
fun main() {
    val demos: List<OpticsDemo> = listOf(
        SunlitCausticsDemo(),
        LiveGemCutterDemo().apply {
            cutTableFacet()
            cutCrownBezelRing()
            cutPavilionCone()
        },
        OpticalPuzzleDemo(),
        AcousticCrystalDemo(),
        MacroInspectorDemo()
    )

    println("Materia 0.4.3.0 — Optics Demos Suite (${demos.size} demos)")
    for (demo in demos) {
        demo.resize(1280, 720)
        demo.update(1f / 60f)
        println(" • [${demo.id.slug}] ${demo.id.title}: ${demo.statusSummary()}")
    }
}
