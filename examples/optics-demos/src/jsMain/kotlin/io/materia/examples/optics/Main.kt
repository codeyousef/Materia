package io.materia.examples.optics

import io.materia.audio.BrowserAudioEngine
import io.materia.audio.HarmonicScale
import io.materia.core.math.Vector3
import io.materia.lighting.ProceduralEnvironmentPreset
import io.materia.optics.CausticBodyKind
import io.materia.optics.CausticsSurfaceMode
import io.materia.optics.OpticalElementKind
import io.materia.optics.OpticalMath
import io.materia.renderer.webgl.OpticalStudioRenderer
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import org.w3c.dom.events.WheelEvent
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val scope = MainScope()

fun main() {
    scope.launch {
        BrowserAudioEngine.unlockOnFirstGesture()
        BrowserAudioEngine.installVisibilityHandling()

        val canvas = document.getElementById("optics-canvas") as HTMLCanvasElement
        val tabsRoot = document.getElementById("demo-tabs") as HTMLElement
        val titleEl = document.getElementById("panel-title") as HTMLElement
        val subtitleEl = document.getElementById("panel-subtitle") as HTMLElement
        val statusEl = document.getElementById("status-pill") as HTMLElement
        val controlsEl = document.getElementById("controls-body") as HTMLElement

        resizeCanvas(canvas)

        val studioRenderer = try {
            OpticalStudioRenderer(canvas).also {
                it.resize(canvas.width, canvas.height)
            }
        } catch (err: Throwable) {
            statusEl.textContent = "WebGL Optical Studio failed: ${err.message}"
            return@launch
        }

        val causticsDemo = SunlitCausticsDemo()
        val gemCutterDemo = LiveGemCutterDemo()
        val puzzleDemo = OpticalPuzzleDemo()
        val acousticDemo = AcousticCrystalDemo { cue ->
            BrowserAudioEngine.playCrystalChime(cue)
        }
        val macroDemo = MacroInspectorDemo()

        val demos: Map<OpticsDemoId, OpticsDemo> = mapOf(
            OpticsDemoId.SUNLIT_CAUSTICS to causticsDemo,
            OpticsDemoId.LIVE_GEM_CUTTER to gemCutterDemo,
            OpticsDemoId.OPTICAL_PUZZLE to puzzleDemo,
            OpticsDemoId.ACOUSTIC_CRYSTAL to acousticDemo,
            OpticsDemoId.MACRO_INSPECTOR to macroDemo
        )

        var activeDemo: OpticsDemo = demos[OpticsDemoId.fromSlug(window.location.hash)] ?: causticsDemo

        fun rebuildControls() {
            titleEl.textContent = activeDemo.id.title
            subtitleEl.textContent = activeDemo.id.subtitle
            controlsEl.innerHTML = ""

            when (val demo = activeDemo) {
                is SunlitCausticsDemo -> {
                    controlsEl.appendChild(buttonRow(
                        "Studio Table" to (demo.surfaceMode == CausticsSurfaceMode.STUDIO_TABLE) to {
                            demo.setSurfaceMode(CausticsSurfaceMode.STUDIO_TABLE); rebuildControls()
                        },
                        "Shallow Water" to (demo.surfaceMode == CausticsSurfaceMode.SHALLOW_WATER) to {
                            demo.setSurfaceMode(CausticsSurfaceMode.SHALLOW_WATER); rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(buttonRow(
                        "+ Prism" to false to { demo.dropBody(CausticBodyKind.PRISM) },
                        "+ Lens" to false to { demo.dropBody(CausticBodyKind.CONVEX_LENS) },
                        "+ Crystal" to false to { demo.dropBody(CausticBodyKind.FACETED_CRYSTAL) }
                    ))
                    controlsEl.appendChild(buttonRow(
                        "Rotate -15°" to false to { demo.rotateSelected(-0.26f) },
                        "Rotate +15°" to false to { demo.rotateSelected(0.26f) },
                        "Reset" to false to { demo.resetDefaultArrangement() }
                    ))
                    controlsEl.appendChild(sliderRow("Size", 50, 185, ((demo.selectedBody()?.scale ?: 1f) * 100).toInt()) { v ->
                        demo.setSelectedScale(v / 100f)
                    })
                    controlsEl.appendChild(hint("Drag canvas to move sun • Shift+Drag to move selected crystal • Click crystal to select"))
                }

                is LiveGemCutterDemo -> {
                    controlsEl.appendChild(buttonRow(
                        "Slice Table" to true to { demo.cutTableFacet() },
                        "Crown Ring (8)" to false to { demo.cutCrownBezelRing() },
                        "Pavilion Cone (8)" to false to { demo.cutPavilionCone() }
                    ))
                    var customAz = 30f
                    var customEl = 38f
                    var customDepth = 0.72f
                    controlsEl.appendChild(sliderRow("Cut Azimuth", 0, 360, 30) { customAz = it.toFloat() })
                    controlsEl.appendChild(sliderRow("Cut Tilt", -60, 75, 38) { customEl = it.toFloat() })
                    controlsEl.appendChild(sliderRow("Cut Depth", 38, 92, 72) { customDepth = it / 100f })
                    controlsEl.appendChild(buttonRow(
                        "Slice Custom Plane" to true to { demo.cutAtAngles(customAz, customEl, customDepth) },
                        "Undo" to false to { demo.undoCut() },
                        "Reset Rough" to false to { demo.resetRoughCrystal() }
                    ))
                    controlsEl.appendChild(hint("Drag to orbit stone • Shift+Drag to freehand-slice a facet"))
                }

                is OpticalPuzzleDemo -> {
                    controlsEl.appendChild(buttonRow(
                        "Level 1" to (demo.currentLevelIndex == 0) to { demo.loadLevel(0); rebuildControls() },
                        "Level 2" to (demo.currentLevelIndex == 1) to { demo.loadLevel(1); rebuildControls() },
                        "Level 3" to (demo.currentLevelIndex == 2) to { demo.loadLevel(2); rebuildControls() }
                    ))
                    val elementButtons = demo.elements().map { el ->
                        val label = "${el.id} (${el.kind.name.lowercase().replace('_', ' ')})"
                        (label to (el.id == demo.selectedElementId)) to {
                            demo.selectElement(el.id); rebuildControls()
                        }
                    }.toTypedArray()
                    controlsEl.appendChild(buttonRow(*elementButtons))
                    controlsEl.appendChild(buttonRow(
                        "-5°" to false to { demo.rotateSelectedDegrees(-5f) },
                        "-0.5°" to false to { demo.rotateSelectedDegrees(-0.5f) },
                        "+0.5°" to false to { demo.rotateSelectedDegrees(0.5f) },
                        "+5°" to false to { demo.rotateSelectedDegrees(5f) }
                    ))
                    controlsEl.appendChild(hint("Click mirror/splitter/diamond to select • Drag or use ←/→ (Shift = micro-nudge)"))
                }

                is AcousticCrystalDemo -> {
                    controlsEl.appendChild(buttonRow(
                        "Lydian" to (demo.synth.scale == HarmonicScale.CRYSTAL_LYDIAN) to {
                            demo.setScale(HarmonicScale.CRYSTAL_LYDIAN); rebuildControls()
                        },
                        "Pentatonic" to (demo.synth.scale == HarmonicScale.MAJOR_PENTATONIC) to {
                            demo.setScale(HarmonicScale.MAJOR_PENTATONIC); rebuildControls()
                        },
                        "Quartal" to (demo.synth.scale == HarmonicScale.QUARTAL_GLASS) to {
                            demo.setScale(HarmonicScale.QUARTAL_GLASS); rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(buttonRow(
                        (if (demo.audioEnabled) "Sound: ON" else "Sound: MUTED") to demo.audioEnabled to {
                            demo.audioEnabled = !demo.audioEnabled; rebuildControls()
                        },
                        (if (demo.autoBreeze) "Breeze: ON" else "Breeze: OFF") to demo.autoBreeze to {
                            demo.autoBreeze = !demo.autoBreeze; rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(hint("Move cursor or tilt phone to sweep light across facets & play chimes"))
                }

                is MacroInspectorDemo -> {
                    controlsEl.appendChild(buttonRow(
                        "Diamond" to (demo.specimen == MacroSpecimen.DIAMOND) to {
                            demo.setSpecimen(MacroSpecimen.DIAMOND); rebuildControls()
                        },
                        "Mercury" to (demo.specimen == MacroSpecimen.MERCURY_PUDDLE) to {
                            demo.setSpecimen(MacroSpecimen.MERCURY_PUDDLE); rebuildControls()
                        },
                        "Glass Marble" to (demo.specimen == MacroSpecimen.CUT_GLASS_MARBLE) to {
                            demo.setSpecimen(MacroSpecimen.CUT_GLASS_MARBLE); rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(buttonRow(
                        "Sunlit Window" to (demo.environment == ProceduralEnvironmentPreset.SUNLIT_WINDOW) to {
                            demo.setEnvironment(ProceduralEnvironmentPreset.SUNLIT_WINDOW); rebuildControls()
                        },
                        "Neon Street" to (demo.environment == ProceduralEnvironmentPreset.NEON_STREET) to {
                            demo.setEnvironment(ProceduralEnvironmentPreset.NEON_STREET); rebuildControls()
                        },
                        "Photo Tent" to (demo.environment == ProceduralEnvironmentPreset.WHITE_PHOTO_TENT) to {
                            demo.setEnvironment(ProceduralEnvironmentPreset.WHITE_PHOTO_TENT); rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(buttonRow(
                        "Orbit Camera" to (demo.dragMode == MacroDragMode.ORBIT_CAMERA) to {
                            demo.dragMode = MacroDragMode.ORBIT_CAMERA; rebuildControls()
                        },
                        "Drag Light" to (demo.dragMode == MacroDragMode.DRAG_LIGHT) to {
                            demo.dragMode = MacroDragMode.DRAG_LIGHT; rebuildControls()
                        }
                    ))
                    controlsEl.appendChild(hint("Drag to orbit/move light • Scroll to zoom • Hold Shift to drag light anytime"))
                }
            }
        }

        fun selectDemo(id: OpticsDemoId) {
            activeDemo = demos[id] ?: causticsDemo
            activeDemo.resize(canvas.width, canvas.height)
            window.location.hash = id.slug
            for (i in 0 until tabsRoot.children.length) {
                val btn = tabsRoot.children.item(i) as? HTMLButtonElement ?: continue
                btn.className = if (btn.getAttribute("data-slug") == id.slug) "demo-tab active" else "demo-tab"
            }
            rebuildControls()
        }

        for (demoId in OpticsDemoId.entries) {
            val btn = document.createElement("button") as HTMLButtonElement
            btn.textContent = demoId.title
            btn.setAttribute("data-slug", demoId.slug)
            btn.className = if (demoId == activeDemo.id) "demo-tab active" else "demo-tab"
            btn.onclick = { selectDemo(demoId) }
            tabsRoot.appendChild(btn)
        }

        selectDemo(activeDemo.id)

        // Pointer & keyboard interaction
        var dragging = false
        var lastX = 0.0
        var lastY = 0.0
        var downX = 0.0
        var downY = 0.0

        canvas.addEventListener("pointerdown", { ev ->
            val me = ev as MouseEvent
            dragging = true
            lastX = me.clientX.toDouble()
            lastY = me.clientY.toDouble()
            downX = lastX
            downY = lastY
        })

        window.addEventListener("pointermove", { ev ->
            val me = ev as MouseEvent
            val rect = canvas.getBoundingClientRect()
            val ndcX = (((me.clientX - rect.left) / rect.width) * 2.0 - 1.0).toFloat()
            val ndcY = (1.0 - ((me.clientY - rect.top) / rect.height) * 2.0).toFloat()
            activeDemo.onPointerMove(ndcX, ndcY)

            if (dragging) {
                val dx = ((me.clientX - lastX) / rect.width.coerceAtLeast(1.0)).toFloat()
                val dy = ((me.clientY - lastY) / rect.height.coerceAtLeast(1.0)).toFloat()
                lastX = me.clientX.toDouble()
                lastY = me.clientY.toDouble()
                activeDemo.onPointerDrag(dx, dy, me.shiftKey)
            }
        })

        window.addEventListener("pointerup", { ev ->
            val me = ev as MouseEvent
            if (dragging) {
                val moved = abs(me.clientX - downX) + abs(me.clientY - downY)
                if (moved < 6.0) {
                    val rect = canvas.getBoundingClientRect()
                    val ndcX = (((me.clientX - rect.left) / rect.width) * 2.0 - 1.0).toFloat()
                    val ndcY = (1.0 - ((me.clientY - rect.top) / rect.height) * 2.0).toFloat()
                    activeDemo.onPointerClick(ndcX, ndcY)
                    if (activeDemo is OpticalPuzzleDemo || activeDemo is SunlitCausticsDemo) {
                        rebuildControls()
                    }
                }
            }
            dragging = false
        })

        canvas.addEventListener("wheel", { ev ->
            val we = ev as WheelEvent
            val macro = activeDemo as? MacroInspectorDemo ?: return@addEventListener
            macro.zoom((we.deltaY * 0.002).toFloat())
        })

        window.addEventListener("keydown", { ev ->
            val ke = ev as KeyboardEvent
            val puzzle = activeDemo as? OpticalPuzzleDemo ?: return@addEventListener
            val step = if (ke.shiftKey) 0.25f else 1.5f
            when (ke.key) {
                "ArrowLeft" -> puzzle.rotateSelectedDegrees(-step)
                "ArrowRight" -> puzzle.rotateSelectedDegrees(step)
            }
        })

        window.addEventListener("deviceorientation", { ev ->
            val dyn = ev.asDynamic()
            val gamma = (dyn.gamma as? Number)?.toFloat() ?: return@addEventListener
            val beta = (dyn.beta as? Number)?.toFloat() ?: return@addEventListener
            acousticDemo.onDeviceTilt(gamma, beta)
        })

        window.onresize = {
            resizeCanvas(canvas)
            studioRenderer.resize(canvas.width, canvas.height)
            activeDemo.resize(canvas.width, canvas.height)
            null
        }

        // Reusable uniform arrays (zero per-frame GC churn)
        val bodyBuf = FloatArray(8 * 4)
        val kindBuf = FloatArray(8)
        val elemBuf = FloatArray(8 * 4)
        val targetBuf = FloatArray(6 * 4)
        val targetColBuf = FloatArray(6 * 3)
        val beamBuf = FloatArray(24 * 4)
        val beamColBuf = FloatArray(24 * 4)
        val shardPosBuf = FloatArray(14 * 4)
        val shardMetaBuf = FloatArray(14 * 4)

        var lastTimestamp = 0.0
        var elapsedSec = 0f

        fun frame(timestamp: Double) {
            val dt = if (lastTimestamp == 0.0) 1f / 60f else ((timestamp - lastTimestamp) / 1000.0).toFloat()
            lastTimestamp = timestamp
            elapsedSec += dt.coerceIn(0f, 0.1f)

            activeDemo.update(dt)

            when (val demo = activeDemo) {
                is SunlitCausticsDemo -> {
                    val list = demo.bodies
                    val count = list.size.coerceAtMost(8)
                    var selIdx = -1
                    for (i in 0 until count) {
                        val b = list[i]
                        bodyBuf[i * 4] = b.positionX
                        bodyBuf[i * 4 + 1] = b.positionZ
                        bodyBuf[i * 4 + 2] = b.rotationY
                        bodyBuf[i * 4 + 3] = b.scale
                        kindBuf[i] = when (b.kind) {
                            CausticBodyKind.PRISM -> 0f
                            CausticBodyKind.CONVEX_LENS -> 1f
                            CausticBodyKind.FACETED_CRYSTAL -> 2f
                        }
                        if (b.id == demo.selectedBodyId) selIdx = i
                    }
                    studioRenderer.renderCaustics(
                        timeSec = elapsedSec,
                        camPos = demo.camera.position,
                        lightDir = demo.currentLightDirection(),
                        isWaterSurface = demo.surfaceMode == CausticsSurfaceMode.SHALLOW_WATER,
                        bodyPosAndScale = bodyBuf,
                        bodyKinds = kindBuf,
                        bodyCount = count,
                        selectedIndex = selIdx
                    )
                }

                is LiveGemCutterDemo -> {
                    val wake = ((demo.cutsApplied / 10f).coerceIn(0f, 1f) * 0.45f +
                        demo.metrics.overallWakefulness * 0.55f).coerceIn(0f, 1f)
                    studioRenderer.renderGemCutter(
                        timeSec = elapsedSec,
                        camPos = demo.camera.position,
                        lightDir = Vector3(0.55f, 0.78f, 0.42f).normalize(),
                        gemYaw = demo.gemMesh.rotation.y,
                        planes = demo.activePlanes,
                        wakefulness = wake,
                        cutsApplied = demo.cutsApplied
                    )
                }

                is OpticalPuzzleDemo -> {
                    val lvl = demo.levels[demo.currentLevelIndex]
                    val els = demo.elements()
                    val eCount = els.size.coerceAtMost(8)
                    var selIdx = -1
                    for (i in 0 until eCount) {
                        val e = els[i]
                        elemBuf[i * 4] = e.position.x
                        elemBuf[i * 4 + 1] = e.position.y
                        elemBuf[i * 4 + 2] = e.angleRad
                        elemBuf[i * 4 + 3] = when (e.kind) {
                            OpticalElementKind.MIRROR -> 0f
                            OpticalElementKind.SPLITTER -> 1f
                            OpticalElementKind.DISPERSIVE_DIAMOND -> 2f
                        }
                        if (e.id == demo.selectedElementId) selIdx = i
                    }
                    val tgs = demo.activeTargetsList()
                    val tCount = tgs.size.coerceAtMost(6)
                    for (i in 0 until tCount) {
                        val t = tgs[i]
                        targetBuf[i * 4] = t.position.x
                        targetBuf[i * 4 + 1] = t.position.y
                        targetBuf[i * 4 + 2] = t.radius
                        targetBuf[i * 4 + 3] = if (t.id in demo.solution.litTargetIds) 1f else 0f
                        targetColBuf[i * 3] = t.requiredBand.color.r
                        targetColBuf[i * 3 + 1] = t.requiredBand.color.g
                        targetColBuf[i * 3 + 2] = t.requiredBand.color.b
                    }
                    val segs = demo.solution.segments
                    val bCount = segs.size.coerceAtMost(24)
                    for (i in 0 until bCount) {
                        val s = segs[i]
                        beamBuf[i * 4] = s.start.x
                        beamBuf[i * 4 + 1] = s.start.y
                        beamBuf[i * 4 + 2] = s.end.x
                        beamBuf[i * 4 + 3] = s.end.y
                        beamColBuf[i * 4] = s.band.color.r
                        beamColBuf[i * 4 + 1] = s.band.color.g
                        beamColBuf[i * 4 + 2] = s.band.color.b
                        beamColBuf[i * 4 + 3] = s.intensity
                    }
                    studioRenderer.renderOpticalPuzzle(
                        timeSec = elapsedSec,
                        camPos = demo.camera.position,
                        roomLuminance = demo.roomLuminance,
                        emitterPos = lvl.emitterOrigin.x to lvl.emitterOrigin.y,
                        elements = elemBuf,
                        elementCount = eCount,
                        selectedElementIdx = selIdx,
                        targets = targetBuf,
                        targetColors = targetColBuf,
                        targetCount = tCount,
                        beamSegments = beamBuf,
                        beamColors = beamColBuf,
                        beamCount = bCount
                    )
                }

                is AcousticCrystalDemo -> {
                    val snaps = demo.shardSnapshots()
                    val count = snaps.size.coerceAtMost(14)
                    for (i in 0 until count) {
                        val s = snaps[i]
                        shardPosBuf[i * 4] = s.x
                        shardPosBuf[i * 4 + 1] = s.y
                        shardPosBuf[i * 4 + 2] = s.z
                        shardPosBuf[i * 4 + 3] = s.rotY
                        val c = OpticalMath.wavelengthToColor(s.wavelengthNm)
                        shardMetaBuf[i * 4] = s.flash
                        shardMetaBuf[i * 4 + 1] = c.r
                        shardMetaBuf[i * 4 + 2] = c.g
                        shardMetaBuf[i * 4 + 3] = c.b
                    }
                    studioRenderer.renderAcousticCrystal(
                        timeSec = elapsedSec,
                        camPos = demo.camera.position,
                        lightDir = demo.currentLightDirection(),
                        shardsPosRot = shardPosBuf,
                        shardsFlashWl = shardMetaBuf
                    )
                }

                is MacroInspectorDemo -> {
                    val cosEl = cos(demo.lightElevation)
                    val lDir = Vector3(
                        cos(demo.lightAzimuth) * cosEl,
                        sin(demo.lightElevation),
                        sin(demo.lightAzimuth) * cosEl
                    ).normalize()
                    val specId = when (demo.specimen) {
                        MacroSpecimen.DIAMOND -> 0
                        MacroSpecimen.MERCURY_PUDDLE -> 1
                        MacroSpecimen.CUT_GLASS_MARBLE -> 2
                    }
                    studioRenderer.renderMacroInspector(
                        timeSec = elapsedSec,
                        camPos = demo.camera.position,
                        lightDir = lDir,
                        specimenId = specId,
                        envPresetId = demo.environment.id
                    )
                }
            }

            statusEl.textContent = activeDemo.statusSummary()
            window.requestAnimationFrame(::frame)
        }
        window.requestAnimationFrame(::frame)
    }
}

private fun buttonRow(vararg items: Pair<Pair<String, Boolean>, () -> Unit>): HTMLElement {
    val row = document.createElement("div") as HTMLElement
    row.className = "btn-row"
    for ((meta, handler) in items) {
        val (label, isPrimary) = meta
        val btn = document.createElement("button") as HTMLButtonElement
        btn.textContent = label
        btn.className = if (isPrimary) "ctrl-btn primary" else "ctrl-btn"
        btn.onclick = { handler() }
        row.appendChild(btn)
    }
    return row
}

private fun sliderRow(label: String, min: Int, max: Int, initial: Int, onChange: (Int) -> Unit): HTMLElement {
    val row = document.createElement("label") as HTMLElement
    row.className = "slider-row"
    val span = document.createElement("span") as HTMLElement
    span.textContent = label
    val input = document.createElement("input") as HTMLInputElement
    input.type = "range"
    input.min = min.toString()
    input.max = max.toString()
    input.value = initial.toString()
    input.oninput = {
        input.value.toIntOrNull()?.let(onChange)
        null
    }
    row.appendChild(span)
    row.appendChild(input)
    return row
}

private fun hint(text: String): HTMLElement {
    val el = document.createElement("div") as HTMLElement
    el.className = "hint-text"
    el.textContent = text
    return el
}

private fun resizeCanvas(canvas: HTMLCanvasElement) {
    val parent = canvas.parentElement ?: document.body
    val cssW = parent?.clientWidth?.takeIf { it > 0 } ?: window.innerWidth
    val cssH = parent?.clientHeight?.takeIf { it > 0 } ?: window.innerHeight
    val dpr = min(window.devicePixelRatio.toFloat().coerceAtLeast(1f), 1.75f)
    canvas.width = (cssW * dpr).toInt().coerceAtLeast(1)
    canvas.height = (cssH * dpr).toInt().coerceAtLeast(1)
    canvas.style.width = "${cssW}px"
    canvas.style.height = "${cssH}px"
}
