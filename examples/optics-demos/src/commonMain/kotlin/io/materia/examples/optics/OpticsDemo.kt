package io.materia.examples.optics

import io.materia.camera.PerspectiveCamera
import io.materia.core.scene.Scene

/**
 * Identifiers for the 5 Materia interactive optics demos.
 */
enum class OpticsDemoId(val slug: String, val title: String, val subtitle: String) {
    SUNLIT_CAUSTICS(
        slug = "caustics",
        title = "Sunlit Caustics Sandbox",
        subtitle = "Drop, rotate & resize prisms, lenses, and stones across a bright sunlit table or shallow water."
    ),
    LIVE_GEM_CUTTER(
        slug = "gem-cutter",
        title = "Live Gem Cutter",
        subtitle = "Slice flat planes off a rough cloudy crystal and watch it wake up with TIR and spectral fire."
    ),
    OPTICAL_PUZZLE(
        slug = "optical-puzzle",
        title = "Optical Puzzle",
        subtitle = "Micro-adjust mirrors, splitters, and diamonds to steer spectral beams into wavelength targets."
    ),
    ACOUSTIC_CRYSTAL(
        slug = "acoustic-crystal",
        title = "Acoustic Crystal Toy",
        subtitle = "Sweep light across floating facets — every glint and rainbow flare triggers a harmonic chime."
    ),
    MACRO_INSPECTOR(
        slug = "macro-inspector",
        title = "Macro Inspector",
        subtitle = "Drag camera and light around a diamond, liquid mercury puddle, or cut glass marble."
    );

    companion object {
        fun fromSlug(slug: String?): OpticsDemoId {
            val clean = slug?.trim()?.removePrefix("#")?.lowercase() ?: return SUNLIT_CAUSTICS
            return entries.firstOrNull { it.slug == clean } ?: SUNLIT_CAUSTICS
        }
    }
}

/**
 * Platform-neutral contract implemented by each Materia optics demo.
 */
interface OpticsDemo {
    val id: OpticsDemoId
    val scene: Scene
    val camera: PerspectiveCamera

    fun resize(width: Int, height: Int) {
        val safeH = if (height > 0) height else 1
        camera.aspect = width.toFloat() / safeH.toFloat()
        camera.updateProjectionMatrix()
    }

    fun update(deltaSeconds: Float)

    /** Pointer drag on canvas in normalized deltas [-1..1]. */
    fun onPointerDrag(dx: Float, dy: Float, shiftKey: Boolean = false) {}

    /** Pointer hover in normalized device coordinates [-1..1]. */
    fun onPointerMove(ndcX: Float, ndcY: Float) {}

    /** Pointer click in normalized device coordinates [-1..1]. */
    fun onPointerClick(ndcX: Float, ndcY: Float) {}

    /** Returns a compact human-readable status readout for HUD & JVM summaries. */
    fun statusSummary(): String
}
