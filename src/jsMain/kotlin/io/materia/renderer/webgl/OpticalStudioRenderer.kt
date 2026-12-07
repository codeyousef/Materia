package io.materia.renderer.webgl

import io.materia.core.math.Plane
import io.materia.core.math.Vector3
import org.khronos.webgl.Float32Array
import org.khronos.webgl.WebGLBuffer
import org.khronos.webgl.WebGLFramebuffer
import org.khronos.webgl.WebGLProgram
import org.khronos.webgl.WebGLRenderingContext
import org.khronos.webgl.WebGLRenderingContext.Companion.ARRAY_BUFFER
import org.khronos.webgl.WebGLRenderingContext.Companion.CLAMP_TO_EDGE
import org.khronos.webgl.WebGLRenderingContext.Companion.COLOR_ATTACHMENT0
import org.khronos.webgl.WebGLRenderingContext.Companion.COMPILE_STATUS
import org.khronos.webgl.WebGLRenderingContext.Companion.FLOAT
import org.khronos.webgl.WebGLRenderingContext.Companion.FRAGMENT_SHADER
import org.khronos.webgl.WebGLRenderingContext.Companion.FRAMEBUFFER
import org.khronos.webgl.WebGLRenderingContext.Companion.LINEAR
import org.khronos.webgl.WebGLRenderingContext.Companion.LINK_STATUS
import org.khronos.webgl.WebGLRenderingContext.Companion.RGBA
import org.khronos.webgl.WebGLRenderingContext.Companion.STATIC_DRAW
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE0
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE_2D
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE_MAG_FILTER
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE_MIN_FILTER
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE_WRAP_S
import org.khronos.webgl.WebGLRenderingContext.Companion.TEXTURE_WRAP_T
import org.khronos.webgl.WebGLRenderingContext.Companion.TRIANGLES
import org.khronos.webgl.WebGLRenderingContext.Companion.UNSIGNED_BYTE
import org.khronos.webgl.WebGLRenderingContext.Companion.VERTEX_SHADER
import org.khronos.webgl.WebGLShader
import org.khronos.webgl.WebGLTexture
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.PI

/**
 * Photorealistic real-time GPU ray-tracing & optical studio renderer for Materia WebGL.
 *
 * Features:
 * - Closed-form convex-polyhedron ray tracing (up to 7 internal TIR bounces)
 * - 7-band CIE spectral Cauchy dispersion & Beer-Lambert optical absorption
 * - 2x2 sub-pixel supersampling (SSAA) for razor-sharp photographic facet edges
 * - High-frequency 360° HDR procedural environments (Sunlit Window, Neon Street, White Photo Tent, Bright Studio)
 * - Lipschitz-1 smooth-min liquid mercury puddle + satellite droplets with capillary ripples
 * - Precision faceted cut glass marble with internal refracted dichroic swirl & micro-bubbles
 * - Sharp Jacobian spectral caustics on travertine limestone or animated shallow sunlit water
 * - Sculpted ray-traced optical puzzle hardware with volumetric beams and honed-slate reflections
 * - ACES filmic tone mapping & optical diffraction starburst glints
 */
class OpticalStudioRenderer(private val canvas: HTMLCanvasElement) {

    enum class Mode(val id: Int) {
        SUNLIT_CAUSTICS(0),
        LIVE_GEM_CUTTER(1),
        OPTICAL_PUZZLE(2),
        ACOUSTIC_CRYSTAL(3),
        MACRO_INSPECTOR(4)
    }

    private val gl: WebGLRenderingContext
    private val quadBuffer: WebGLBuffer
    private val programs = mutableMapOf<Mode, WebGLProgram>()
    private val postProgram: WebGLProgram
    private var sceneFbo: WebGLFramebuffer? = null
    private var sceneColorTex: WebGLTexture? = null
    private var fboWidth: Int = 0
    private var fboHeight: Int = 0
    private var currentFrameTime: Float = 0f

    init {
        val attrs = js("({ antialias: true, alpha: false, powerPreference: 'high-performance' })")
        val raw: dynamic = canvas.getContext("webgl2", attrs)
            ?: canvas.getContext("webgl2")
            ?: canvas.getContext("webgl", attrs)
            ?: canvas.getContext("webgl")
            ?: canvas.getContext("experimental-webgl", attrs)
            ?: canvas.getContext("experimental-webgl")
        if (raw == null || raw == undefined) {
            error("Unable to initialize WebGL context for OpticalStudioRenderer")
        }
        gl = raw.unsafeCast<WebGLRenderingContext>()

        quadBuffer = gl.createBuffer() ?: error("Unable to create fullscreen quad buffer")
        gl.bindBuffer(ARRAY_BUFFER, quadBuffer)
        val quadVerts = Float32Array(
            arrayOf(
                -1f, -1f, 1f, -1f, -1f, 1f,
                -1f, 1f, 1f, -1f, 1f, 1f
            )
        )
        gl.bufferData(ARRAY_BUFFER, quadVerts, STATIC_DRAW)

        programs[Mode.SUNLIT_CAUSTICS] = buildProgram(SUNLIT_CAUSTICS_FRAG, "caustics")
        programs[Mode.LIVE_GEM_CUTTER] = buildProgram(LIVE_GEM_CUTTER_FRAG, "gem-cutter")
        programs[Mode.OPTICAL_PUZZLE] = buildProgram(OPTICAL_PUZZLE_FRAG, "optical-puzzle")
        programs[Mode.ACOUSTIC_CRYSTAL] = buildProgram(ACOUSTIC_CRYSTAL_FRAG, "acoustic-crystal")
        programs[Mode.MACRO_INSPECTOR] = buildProgram(MACRO_INSPECTOR_FRAG, "macro-inspector")
        postProgram = buildStandaloneProgram(POST_PROCESS_FRAG, "optical-post")
        ensureFbo(canvas.width.coerceAtLeast(1), canvas.height.coerceAtLeast(1))
    }

    fun resize(width: Int, height: Int) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        ensureFbo(w, h)
        gl.viewport(0, 0, w, h)
    }

    private fun ensureFbo(width: Int, height: Int) {
        if (sceneFbo != null && fboWidth == width && fboHeight == height) return
        sceneColorTex?.let { gl.deleteTexture(it) }
        sceneFbo?.let { gl.deleteFramebuffer(it) }

        val tex = gl.createTexture() ?: error("Unable to create HDR scene texture")
        gl.bindTexture(TEXTURE_2D, tex)
        gl.texParameteri(TEXTURE_2D, TEXTURE_MIN_FILTER, LINEAR)
        gl.texParameteri(TEXTURE_2D, TEXTURE_MAG_FILTER, LINEAR)
        gl.texParameteri(TEXTURE_2D, TEXTURE_WRAP_S, CLAMP_TO_EDGE)
        gl.texParameteri(TEXTURE_2D, TEXTURE_WRAP_T, CLAMP_TO_EDGE)
        gl.texImage2D(TEXTURE_2D, 0, RGBA, width, height, 0, RGBA, UNSIGNED_BYTE, null)

        val fbo = gl.createFramebuffer() ?: error("Unable to create HDR scene framebuffer")
        gl.bindFramebuffer(FRAMEBUFFER, fbo)
        gl.framebufferTexture2D(FRAMEBUFFER, COLOR_ATTACHMENT0, TEXTURE_2D, tex, 0)
        gl.bindFramebuffer(FRAMEBUFFER, null)
        gl.bindTexture(TEXTURE_2D, null)

        sceneColorTex = tex
        sceneFbo = fbo
        fboWidth = width
        fboHeight = height
    }

    private fun beginPass(mode: Mode, timeSec: Float, camPos: Vector3, camTarget: Vector3, fovDeg: Float): WebGLProgram {
        currentFrameTime = timeSec
        val w = canvas.width.coerceAtLeast(1)
        val h = canvas.height.coerceAtLeast(1)
        ensureFbo(w, h)

        gl.bindFramebuffer(FRAMEBUFFER, sceneFbo)
        gl.viewport(0, 0, fboWidth, fboHeight)

        val prog = programs[mode] ?: error("Missing shader program for $mode")
        gl.useProgram(prog)
        gl.bindBuffer(ARRAY_BUFFER, quadBuffer)
        val posLoc = gl.getAttribLocation(prog, "aPos")
        if (posLoc >= 0) {
            gl.enableVertexAttribArray(posLoc)
            gl.vertexAttribPointer(posLoc, 2, FLOAT, false, 0, 0)
        }
        gl.uniform2f(gl.getUniformLocation(prog, "uRes"), fboWidth.toFloat(), fboHeight.toFloat())
        gl.uniform1f(gl.getUniformLocation(prog, "uTime"), timeSec)
        gl.uniform3f(gl.getUniformLocation(prog, "uCamPos"), camPos.x, camPos.y, camPos.z)
        gl.uniform3f(gl.getUniformLocation(prog, "uCamTarget"), camTarget.x, camTarget.y, camTarget.z)
        gl.uniform1f(gl.getUniformLocation(prog, "uFov"), fovDeg * PI.toFloat() / 180f)
        return prog
    }

    private fun finishPass() {
        // Pass 1: Render HDR optical scene into offscreen texture
        gl.drawArrays(TRIANGLES, 0, 6)

        // Pass 2: Photographic HDR Bloom + 6-Point Diffraction Starburst + Film Grain + ACES
        gl.bindFramebuffer(FRAMEBUFFER, null)
        gl.viewport(0, 0, canvas.width.coerceAtLeast(1), canvas.height.coerceAtLeast(1))
        gl.useProgram(postProgram)
        gl.bindBuffer(ARRAY_BUFFER, quadBuffer)
        val posLoc = gl.getAttribLocation(postProgram, "aPos")
        if (posLoc >= 0) {
            gl.enableVertexAttribArray(posLoc)
            gl.vertexAttribPointer(posLoc, 2, FLOAT, false, 0, 0)
        }
        gl.activeTexture(TEXTURE0)
        gl.bindTexture(TEXTURE_2D, sceneColorTex)
        gl.uniform1i(gl.getUniformLocation(postProgram, "uSceneTex"), 0)
        gl.uniform2f(gl.getUniformLocation(postProgram, "uRes"), fboWidth.toFloat(), fboHeight.toFloat())
        gl.uniform1f(gl.getUniformLocation(postProgram, "uTime"), currentFrameTime)
        gl.drawArrays(TRIANGLES, 0, 6)
    }

    fun renderCaustics(
        timeSec: Float,
        camPos: Vector3,
        lightDir: Vector3,
        isWaterSurface: Boolean,
        bodyPosAndScale: FloatArray,
        bodyKinds: FloatArray,
        bodyCount: Int,
        selectedIndex: Int
    ) {
        val prog = beginPass(Mode.SUNLIT_CAUSTICS, timeSec, camPos, Vector3(0f, 0.1f, 0f), 40f)
        gl.uniform3f(gl.getUniformLocation(prog, "uLightDir"), lightDir.x, lightDir.y, lightDir.z)
        gl.uniform1f(gl.getUniformLocation(prog, "uIsWater"), if (isWaterSurface) 1f else 0f)
        gl.uniform1i(gl.getUniformLocation(prog, "uBodyCount"), bodyCount.coerceIn(0, 8))
        gl.uniform1i(gl.getUniformLocation(prog, "uSelectedIdx"), selectedIndex)
        gl.uniform4fv(gl.getUniformLocation(prog, "uBodies"), Float32Array(bodyPosAndScale.toTypedArray()))
        gl.uniform1fv(gl.getUniformLocation(prog, "uBodyKinds"), Float32Array(bodyKinds.toTypedArray()))
        finishPass()
    }

    fun renderGemCutter(
        timeSec: Float,
        camPos: Vector3,
        lightDir: Vector3,
        gemYaw: Float,
        planes: List<Plane>,
        wakefulness: Float,
        cutsApplied: Int
    ) {
        val prog = beginPass(Mode.LIVE_GEM_CUTTER, timeSec, camPos, Vector3(0f, 0f, 0f), 36f)
        gl.uniform3f(gl.getUniformLocation(prog, "uLightDir"), lightDir.x, lightDir.y, lightDir.z)
        gl.uniform1f(gl.getUniformLocation(prog, "uGemYaw"), gemYaw)
        gl.uniform1f(gl.getUniformLocation(prog, "uWake"), wakefulness.coerceIn(0f, 1f))
        gl.uniform1f(gl.getUniformLocation(prog, "uCuts"), cutsApplied.toFloat())

        val maxPlanes = 42
        val count = planes.size.coerceAtMost(maxPlanes)
        val planeBuf = FloatArray(maxPlanes * 4)
        for (i in 0 until count) {
            val p = planes[i]
            planeBuf[i * 4] = p.normal.x
            planeBuf[i * 4 + 1] = p.normal.y
            planeBuf[i * 4 + 2] = p.normal.z
            planeBuf[i * 4 + 3] = -p.constant
        }
        gl.uniform1i(gl.getUniformLocation(prog, "uPlaneCount"), count)
        gl.uniform4fv(gl.getUniformLocation(prog, "uPlanes"), Float32Array(planeBuf.toTypedArray()))
        finishPass()
    }

    fun renderOpticalPuzzle(
        timeSec: Float,
        camPos: Vector3,
        roomLuminance: Float,
        emitterPos: Pair<Float, Float>,
        elements: FloatArray,
        elementCount: Int,
        selectedElementIdx: Int,
        targets: FloatArray,
        targetColors: FloatArray,
        targetCount: Int,
        beamSegments: FloatArray,
        beamColors: FloatArray,
        beamCount: Int
    ) {
        val prog = beginPass(Mode.OPTICAL_PUZZLE, timeSec, camPos, Vector3(0f, 0f, 0.2f), 38f)
        gl.uniform1f(gl.getUniformLocation(prog, "uRoomLum"), roomLuminance.coerceIn(0f, 1f))
        gl.uniform2f(gl.getUniformLocation(prog, "uEmitter"), emitterPos.first, emitterPos.second)
        gl.uniform1i(gl.getUniformLocation(prog, "uElemCount"), elementCount.coerceIn(0, 8))
        gl.uniform1i(gl.getUniformLocation(prog, "uSelectedIdx"), selectedElementIdx)
        gl.uniform4fv(gl.getUniformLocation(prog, "uElements"), Float32Array(elements.toTypedArray()))
        gl.uniform1i(gl.getUniformLocation(prog, "uTargetCount"), targetCount.coerceIn(0, 6))
        gl.uniform4fv(gl.getUniformLocation(prog, "uTargets"), Float32Array(targets.toTypedArray()))
        gl.uniform3fv(gl.getUniformLocation(prog, "uTargetColors"), Float32Array(targetColors.toTypedArray()))
        gl.uniform1i(gl.getUniformLocation(prog, "uBeamCount"), beamCount.coerceIn(0, 24))
        gl.uniform4fv(gl.getUniformLocation(prog, "uBeams"), Float32Array(beamSegments.toTypedArray()))
        gl.uniform4fv(gl.getUniformLocation(prog, "uBeamColors"), Float32Array(beamColors.toTypedArray()))
        finishPass()
    }

    fun renderAcousticCrystal(
        timeSec: Float,
        camPos: Vector3,
        lightDir: Vector3,
        shardsPosRot: FloatArray,
        shardsFlashWl: FloatArray
    ) {
        val prog = beginPass(Mode.ACOUSTIC_CRYSTAL, timeSec, camPos, Vector3(0f, 0f, 0f), 40f)
        gl.uniform3f(gl.getUniformLocation(prog, "uLightDir"), lightDir.x, lightDir.y, lightDir.z)
        gl.uniform4fv(gl.getUniformLocation(prog, "uShards"), Float32Array(shardsPosRot.toTypedArray()))
        gl.uniform4fv(gl.getUniformLocation(prog, "uShardMeta"), Float32Array(shardsFlashWl.toTypedArray()))
        finishPass()
    }

    fun renderMacroInspector(
        timeSec: Float,
        camPos: Vector3,
        lightDir: Vector3,
        specimenId: Int,
        envPresetId: Int
    ) {
        val prog = beginPass(Mode.MACRO_INSPECTOR, timeSec, camPos, Vector3(0f, 0f, 0f), 32f)
        gl.uniform3f(gl.getUniformLocation(prog, "uLightDir"), lightDir.x, lightDir.y, lightDir.z)
        gl.uniform1i(gl.getUniformLocation(prog, "uSpecimen"), specimenId)
        gl.uniform1i(gl.getUniformLocation(prog, "uEnvPreset"), envPresetId)
        finishPass()
    }

    fun dispose() {
        for (p in programs.values) gl.deleteProgram(p)
        programs.clear()
        gl.deleteProgram(postProgram)
        sceneColorTex?.let { gl.deleteTexture(it) }
        sceneFbo?.let { gl.deleteFramebuffer(it) }
        sceneColorTex = null
        sceneFbo = null
        gl.deleteBuffer(quadBuffer)
    }

    private fun buildProgram(fragmentBody: String, label: String): WebGLProgram =
        buildStandaloneProgram(COMMON_OPTICAL_GLSL + "\n" + fragmentBody, label)

    private fun buildStandaloneProgram(fragmentSource: String, label: String): WebGLProgram {
        val vs = compile(VERTEX_SHADER, FULLSCREEN_VERT, "$label.vert")
        val fs = compile(FRAGMENT_SHADER, fragmentSource, "$label.frag")
        val prog = gl.createProgram() ?: error("createProgram failed for $label")
        gl.attachShader(prog, vs)
        gl.attachShader(prog, fs)
        gl.linkProgram(prog)
        val ok = gl.getProgramParameter(prog, LINK_STATUS) as? Boolean ?: false
        gl.deleteShader(vs)
        gl.deleteShader(fs)
        if (!ok) {
            val log = gl.getProgramInfoLog(prog) ?: "Unknown link error"
            gl.deleteProgram(prog)
            error("OpticalStudioRenderer link error ($label): $log")
        }
        return prog
    }

    private fun compile(type: Int, src: String, label: String): WebGLShader {
        val sh = gl.createShader(type) ?: error("createShader failed for $label")
        gl.shaderSource(sh, src)
        gl.compileShader(sh)
        val ok = gl.getShaderParameter(sh, COMPILE_STATUS) as? Boolean ?: false
        if (!ok) {
            val log = gl.getShaderInfoLog(sh) ?: "Unknown compile error"
            gl.deleteShader(sh)
            error("OpticalStudioRenderer compile error ($label): $log")
        }
        return sh
    }

    companion object {
        private const val FULLSCREEN_VERT = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val COMMON_OPTICAL_GLSL = """
            precision highp float;
            varying vec2 vUv;
            uniform vec2 uRes;
            uniform float uTime;
            uniform vec3 uCamPos;
            uniform vec3 uCamTarget;
            uniform float uFov;

            const float PI = 3.14159265359;

            float hash12(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            vec2 hash22(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.xx + p3.yz) * p3.zy);
            }

            float vnoise(vec2 p) {
                vec2 i = floor(p);
                vec2 f = fract(p);
                f = f * f * (3.0 - 2.0 * f);
                float a = hash12(i);
                float b = hash12(i + vec2(1.0, 0.0));
                float c = hash12(i + vec2(0.0, 1.0));
                float d = hash12(i + vec2(1.0, 1.0));
                return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
            }

            float fbm(vec2 p) {
                float v = 0.0;
                float a = 0.5;
                mat2 m = mat2(0.80, 0.60, -0.60, 0.80);
                for (int i = 0; i < 4; i++) {
                    v += a * vnoise(p);
                    p = m * p * 2.04 + vec2(17.1, 31.7);
                    a *= 0.5;
                }
                return v;
            }

            // Crisp cellular Voronoi edge distance for realistic water caustics
            float voronoiCaustic(vec2 x, float t) {
                vec2 n = floor(x);
                vec2 f = fract(x);
                float md1 = 8.0;
                float md2 = 8.0;
                for (int j = -1; j <= 1; j++) {
                    for (int i = -1; i <= 1; i++) {
                        vec2 g = vec2(float(i), float(j));
                        vec2 o = hash22(n + g);
                        o = 0.5 + 0.44 * sin(t * 1.15 + 6.2831 * o);
                        vec2 r = g + o - f;
                        float d = dot(r, r);
                        if (d < md1) {
                            md2 = md1;
                            md1 = d;
                        } else if (d < md2) {
                            md2 = d;
                        }
                    }
                }
                float edge = sqrt(md2) - sqrt(md1);
                return pow(clamp(1.0 - edge * 2.4, 0.0, 1.0), 5.0);
            }

            mat2 rot2(float a) {
                float c = cos(a), s = sin(a);
                return mat2(c, -s, s, c);
            }

            vec3 getCameraRayOffset(vec2 pixelOffset, out vec3 camRight, out vec3 camUp, out vec3 camFwd) {
                camFwd = normalize(uCamTarget - uCamPos);
                camRight = normalize(cross(camFwd, vec3(0.0, 1.0, 0.0)));
                camUp = cross(camRight, camFwd);
                vec2 p = (gl_FragCoord.xy + pixelOffset - 0.5 * uRes) / max(1.0, uRes.y);
                float focal = 0.5 / tan(uFov * 0.5);
                return normalize(camRight * p.x + camUp * p.y + camFwd * focal);
            }

            vec3 getCameraRay(out vec3 camRight, out vec3 camUp, out vec3 camFwd) {
                return getCameraRayOffset(vec2(0.0), camRight, camUp, camFwd);
            }

            // 7-band normalized CIE-inspired spectral weights (sum ~= vec3(1.0))
            vec3 spectralWeight(int i) {
                if (i == 0) return vec3(0.46, 0.02, 0.00); // 655nm Ruby Red
                if (i == 1) return vec3(0.36, 0.16, 0.00); // 605nm Amber
                if (i == 2) return vec3(0.18, 0.30, 0.00); // 570nm Gold
                if (i == 3) return vec3(0.00, 0.36, 0.08); // 530nm Emerald
                if (i == 4) return vec3(0.00, 0.16, 0.32); // 490nm Cyan
                if (i == 5) return vec3(0.02, 0.00, 0.40); // 455nm Sapphire
                return vec3(0.10, 0.00, 0.24);             // 420nm Violet
            }

            float spectralOffset(int i) {
                return (float(i) - 3.0) / 3.0;
            }

            float fresnelSchlick(float cosTheta, float ior) {
                float r0 = (1.0 - ior) / (1.0 + ior);
                r0 = r0 * r0;
                return r0 + (1.0 - r0) * pow(clamp(1.0 - cosTheta, 0.0, 1.0), 5.0);
            }

            // High-frequency photographic 360-degree HDR studio & real-world environments
            // preset: 0=Sunlit Window, 1=Neon Street, 2=White Photo Tent, 3=Bright Sunlit Studio
            vec3 sampleHDR(vec3 d, int preset, vec3 lightDir, float softness) {
                vec3 dir = normalize(d);
                vec3 L = normalize(lightDir);
                float az = atan(dir.z, dir.x);
                float el = asin(clamp(dir.y, -1.0, 1.0));

                if (preset == 1) {
                    // NEON STREET: towering dark skyscrapers with lit office windows, glowing neon signs & wet road
                    vec3 sky = mix(vec3(0.04, 0.03, 0.08), vec3(0.008, 0.012, 0.032), clamp(dir.y * 1.6 + 0.1, 0.0, 1.0));

                    // Multi-layered skyscraper skyline with lit window grids
                    float colId = floor(az * 7.5);
                    float colLocal = fract(az * 7.5);
                    float bHeight = 0.08 + 0.38 * hash12(vec2(colId, 3.1));
                    float inBldg = step(-0.04, dir.y) * step(dir.y, bHeight);
                    vec3 col = sky;
                    if (inBldg > 0.5) {
                        vec3 facade = vec3(0.014, 0.017, 0.028);
                        // Lit office window grid
                        vec2 wUv = vec2(colLocal * 6.0, dir.y * 36.0);
                        vec2 wCell = floor(wUv);
                        vec2 wF = fract(wUv);
                        float wMask = smoothstep(0.18, 0.28, wF.x) * smoothstep(0.82, 0.72, wF.x) *
                                      smoothstep(0.22, 0.32, wF.y) * smoothstep(0.78, 0.68, wF.y);
                        float litSeed = hash12(wCell + vec2(colId * 13.0, 5.0));
                        if (litSeed > 0.68) {
                            vec3 wCol = mix(vec3(1.5, 1.15, 0.65), vec3(0.65, 1.15, 1.6), hash12(wCell + 19.0));
                            facade += wCol * wMask * mix(1.0, 0.45, softness);
                        }
                        col = facade;
                    }

                    // Vivid glowing neon tube billboards (high dynamic range > 4.0 for crisp mirror & diamond fire)
                    float e = mix(0.012, 0.11, softness);
                    float s1 = smoothstep(0.22 + e, 0.16 - e, abs(dir.x + 0.66)) * smoothstep(0.36 + e, 0.28 - e, abs(dir.y - 0.18)) * smoothstep(-0.2, 0.3, dir.z + 0.4);
                    float s2 = smoothstep(0.20 + e, 0.14 - e, abs(dir.x - 0.64)) * smoothstep(0.40 + e, 0.32 - e, abs(dir.y - 0.14)) * smoothstep(-0.2, 0.3, dir.z + 0.5);
                    float s3 = smoothstep(0.30 + e, 0.20 - e, abs(dir.z + 0.72)) * smoothstep(0.14 + e, 0.08 - e, abs(dir.y - 0.32));
                    float s4 = smoothstep(0.48 + e, 0.36 - e, abs(dir.x)) * smoothstep(0.08 + e, 0.04 - e, abs(dir.y - 0.55));
                    // Segmented neon tube bars inside billboards
                    float tubes1 = 0.55 + 0.45 * sin(dir.y * 55.0);
                    float tubes2 = 0.55 + 0.45 * sin(dir.z * 48.0);
                    col += vec3(0.05, 3.6, 4.8) * s1 * mix(tubes1, 1.0, softness);
                    col += vec3(4.8, 0.18, 2.9) * s2 * mix(tubes2, 1.0, softness);
                    col += vec3(4.4, 1.8, 0.25) * s3;
                    col += vec3(0.4, 2.1, 3.8) * s4;

                    // Street-level bokeh orbs
                    float bCell = floor(az * 16.0);
                    float bF = fract(az * 16.0) - 0.5;
                    float bh = (hash12(vec2(bCell, 7.3)) - 0.35) * 0.20;
                    float dB = length(vec2(bF * 0.22, dir.y - bh));
                    float bokeh = smoothstep(0.042 + softness * 0.045, 0.008, dB);
                    vec3 bCol = mix(vec3(0.15, 2.4, 3.2), vec3(3.4, 0.35, 1.8), hash12(vec2(bCell, 11.1)));
                    col += bCol * bokeh * 1.4;

                    // Rain-slicked wet asphalt specular reflection below horizon
                    if (dir.y < 0.0) {
                        float streak = 0.45 + 0.55 * sin(az * 34.0 + fbm(vec2(az * 6.0, dir.y * 12.0)) * 5.0);
                        vec3 wet = vec3(0.02, 0.025, 0.045);
                        wet += vec3(0.05, 1.6, 2.2) * smoothstep(0.5, 0.0, abs(dir.x + 0.55)) * streak * 0.65;
                        wet += vec3(2.2, 0.14, 1.4) * smoothstep(0.5, 0.0, abs(dir.x - 0.55)) * streak * 0.65;
                        wet += vec3(1.8, 0.85, 0.18) * smoothstep(0.45, 0.0, abs(dir.z + 0.6)) * streak * 0.45;
                        col = mix(col, wet, smoothstep(0.0, -0.045, dir.y));
                    }

                    float kDot = max(0.0, dot(dir, L));
                    col += vec3(1.8, 0.9, 2.8) * pow(kDot, mix(220.0, 22.0, softness)) * 4.5;
                    return col;
                }

                if (preset == 2) {
                    // WHITE PHOTOGRAPHY TENT: luxury jewelry studio cyclorama with crisp softboxes & black negative-fill cards
                    float grad = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);
                    float weave = 0.985 + 0.015 * sin(az * 40.0) * cos(el * 40.0);
                    vec3 col = mix(vec3(0.68, 0.70, 0.74), vec3(0.95, 0.96, 0.98), grad) * mix(weave, 1.0, softness);

                    float e = mix(0.012, 0.08, softness);
                    // Overhead main softbox with studio grid contrast
                    float topBox = smoothstep(0.56 + e, 0.48 - e, abs(dir.x)) *
                                   smoothstep(0.56 + e, 0.48 - e, abs(dir.z)) *
                                   smoothstep(0.50 - e, 0.58 + e, dir.y);
                    // Twin side strip softboxes
                    float leftStrip = smoothstep(0.32 + e, 0.24 - e, abs(dir.y - 0.18)) * smoothstep(-0.62 + e, -0.72 - e, dir.x);
                    float rightStrip = smoothstep(0.32 + e, 0.24 - e, abs(dir.y - 0.20)) * smoothstep(0.62 - e, 0.72 + e, dir.x);
                    col += vec3(3.4, 3.45, 3.55) * topBox;
                    col += vec3(2.2, 2.25, 2.35) * (leftStrip + rightStrip);

                    // Matte black studio negative-fill cards (essential for diamond hearts/arrows & mercury contrast!)
                    float flag1 = smoothstep(0.16 + e, 0.11 - e, abs(dir.x - 0.34)) *
                                  smoothstep(0.46 + e, 0.38 - e, abs(dir.y - 0.12)) *
                                  smoothstep(0.12, 0.24, dir.z);
                    float flag2 = smoothstep(0.14 + e, 0.09 - e, abs(dir.x + 0.46)) *
                                  smoothstep(0.40 + e, 0.32 - e, abs(dir.y - 0.04)) *
                                  smoothstep(-0.08, -0.22, dir.z);
                    float flag3 = smoothstep(0.28 + e, 0.20 - e, abs(dir.x)) *
                                  smoothstep(0.12 + e, 0.08 - e, abs(dir.y + 0.18)) *
                                  smoothstep(0.25, 0.40, dir.z);
                    col *= (1.0 - 0.96 * max(max(flag1, flag2), flag3));

                    float kDot = max(0.0, dot(dir, L));
                    col += vec3(5.2, 5.2, 5.3) * pow(kDot, mix(260.0, 26.0, softness));
                    return col;
                }

                if (preset == 3) {
                    // BRIGHT SUNLIT STUDIO: crisp sunlit sky dome, warm limestone bounce, blazing sun
                    float h = dir.y;
                    vec3 sky = mix(vec3(0.94, 0.95, 0.97), vec3(0.36, 0.62, 0.96), clamp(pow(max(h, 0.0), 0.62), 0.0, 1.0));
                    // Subtle wispy sunlit clouds
                    float clouds = fbm(dir.xz / (max(0.12, h + 0.15)) * 1.4);
                    sky = mix(sky, vec3(1.05, 1.04, 1.02), smoothstep(0.52, 0.78, clouds) * smoothstep(0.0, 0.35, h) * 0.45);
                    vec3 ground = mix(vec3(0.86, 0.82, 0.76), vec3(0.60, 0.54, 0.46), clamp(-h * 2.2, 0.0, 1.0));
                    vec3 col = mix(ground, sky, smoothstep(-0.03, 0.05, h));
                    float sunDot = max(0.0, dot(dir, L));
                    col += vec3(1.1, 0.94, 0.76) * pow(sunDot, 10.0) * 0.70;
                    col += vec3(8.5, 7.6, 6.2) * pow(sunDot, mix(340.0, 26.0, softness));
                    return col;
                }

                // PRESET 0: SUNLIT WINDOW: warm plaster room, oak floorboards, sunlit mullioned window & outdoor foliage
                float h = dir.y;
                float plaster = 0.95 + 0.08 * fbm(vec2(az * 4.0, el * 5.0));
                vec3 wall = mix(vec3(0.24, 0.22, 0.20), vec3(0.66, 0.63, 0.58), clamp(h * 0.6 + 0.42, 0.0, 1.0)) * plaster;
                // Subtle ceiling beam shadow & corner contrast
                wall *= (0.78 + 0.22 * cos(az * 2.0));
                if (h < -0.14) {
                    // Warm sunlit oak wood floor with plank lines
                    float planks = 0.92 + 0.08 * sin(dir.x / max(0.1, -h) * 24.0);
                    vec3 oak = vec3(0.42, 0.31, 0.21) * planks;
                    wall = mix(wall, oak, smoothstep(-0.14, -0.32, h));
                }

                // Large sunlit casement window with oak mullions + dappled outside foliage
                float e = mix(0.012, 0.075, softness);
                float winX = smoothstep(0.18 - e, 0.24 + e, dir.x);
                float winZ = smoothstep(0.58 + e, 0.50 - e, abs(dir.z - 0.04));
                float winY = smoothstep(0.48 + e, 0.40 - e, abs(dir.y - 0.26));
                float inWin = winX * winZ * winY;

                float mullionH = smoothstep(0.030 + e * 0.35, 0.015, abs(dir.y - 0.26));
                float mullionV = smoothstep(0.030 + e * 0.35, 0.015, abs(dir.z - 0.04));
                float frame = max(
                    smoothstep(0.04, 0.01, abs(abs(dir.z - 0.04) - 0.53)),
                    smoothstep(0.04, 0.01, abs(abs(dir.y - 0.26) - 0.43))
                );
                float woodMask = max(max(mullionH, mullionV), frame);

                // Sunlit sky + soft green outdoor tree silhouette outside the window
                vec3 outSky = mix(vec3(2.4, 2.1, 1.65), vec3(1.15, 1.75, 2.75), clamp((dir.y + 0.1) * 1.4, 0.0, 1.0));
                float foliage = smoothstep(0.54, 0.72, fbm(vec2(dir.z * 7.5 + 2.0, dir.y * 7.5))) * smoothstep(0.45, -0.05, dir.y);
                outSky = mix(outSky, vec3(0.32, 0.48, 0.24), foliage * 0.55);

                vec3 col = mix(wall, mix(outSky, vec3(0.11, 0.08, 0.06), woodMask), inWin);

                // Soft cool skylight fill on opposite side
                float fillWin = smoothstep(-0.52 + e, -0.66 - e, dir.x) * smoothstep(0.44 + e, 0.34 - e, abs(dir.y - 0.18));
                col += vec3(0.75, 0.88, 1.08) * fillWin;

                // Intense direct sun disc + warm Mie corona
                float sunDot = max(0.0, dot(dir, L));
                col += vec3(1.3, 1.05, 0.74) * pow(sunDot, 14.0) * 0.65;
                col += vec3(9.5, 8.4, 6.6) * pow(sunDot, mix(360.0, 28.0, softness));
                return col;
            }

            // Encode linear HDR radiance into RGBA8 texture (RGB=soft-compressed HDR, A=bloom/glint excess)
            vec4 encodeHDR(vec3 x) {
                vec3 c = max(x, vec3(0.0));
                float peak = max(c.r, max(c.g, c.b));
                float bloomMask = clamp((peak - 1.15) / 4.2, 0.0, 1.0);
                vec3 compressed = c / (vec3(1.0) + c * 0.28);
                return vec4(clamp(compressed, 0.0, 1.0), bloomMask);
            }

            // ACES Filmic Tone Mapping + sRGB gamma (used by post-process pass)
            vec3 toneMapACES(vec3 x) {
                x = max(x, vec3(0.0));
                vec3 mapped = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
                return pow(clamp(mapped, 0.0, 1.0), vec3(1.0 / 2.2));
            }
        """

        /**
         * PASS 2: Photographic HDR Post-Process
         * - Decodes HDR radiance from FBO
         * - 16-tap wide optical bloom + 12-tap 6-point diffraction starburst streaks on specular peaks
         * - Subtle optical lens edge chromatic aberration
         * - ACES Filmic tone mapping + delicate photographic micro-grain
         */
        private const val POST_PROCESS_FRAG = """
            precision highp float;
            varying vec2 vUv;
            uniform sampler2D uSceneTex;
            uniform vec2 uRes;
            uniform float uTime;

            vec3 decodeHDR(vec3 enc) {
                vec3 e = clamp(enc, 0.0, 0.992);
                return e / max(vec3(0.02), vec3(1.0) - e * 0.28);
            }

            float grainHash(vec2 p) {
                vec3 p3 = fract(vec3(p.xyx) * 0.1031);
                p3 += dot(p3, p3.yzx + 33.33);
                return fract((p3.x + p3.y) * p3.z);
            }

            vec3 acesFilmic(vec3 x) {
                x = max(x, vec3(0.0));
                vec3 mapped = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
                return pow(clamp(mapped, 0.0, 1.0), vec3(1.0 / 2.2));
            }

            void main() {
                vec2 texel = 1.0 / max(vec2(1.0), uRes);
                vec2 fromCenter = vUv - 0.5;
                float r2 = dot(fromCenter, fromCenter);

                // Subtle photographic lens peripheral chromatic aberration
                vec2 caShift = fromCenter * r2 * 0.0085;
                float rEnc = texture2D(uSceneTex, clamp(vUv + caShift, 0.0, 1.0)).r;
                vec4 centerTap = texture2D(uSceneTex, vUv);
                float bEnc = texture2D(uSceneTex, clamp(vUv - caShift, 0.0, 1.0)).b;
                vec3 hdr = decodeHDR(vec3(rEnc, centerTap.g, bEnc));

                // Multi-scale circular optical bloom around bright specular/caustic/laser peaks
                vec3 bloom = vec3(0.0);
                for (int ring = 1; ring <= 2; ring++) {
                    float rad = float(ring) * 4.5;
                    float wRing = (ring == 1) ? 0.65 : 0.35;
                    for (int k = 0; k < 8; k++) {
                        float a = float(k) * 0.78539816 + float(ring) * 0.3927;
                        vec2 off = vec2(cos(a), sin(a)) * rad * texel;
                        vec4 s = texture2D(uSceneTex, clamp(vUv + off, 0.0, 1.0));
                        bloom += decodeHDR(s.rgb) * s.a * wRing;
                    }
                }
                bloom *= 0.042;

                // 6-point camera-aperture diffraction starburst streaks off blazing diamond & laser glints!
                vec3 star = vec3(0.0);
                for (int axis = 0; axis < 3; axis++) {
                    float ang = float(axis) * 1.04719755 + 0.26;
                    vec2 dir = vec2(cos(ang), sin(ang)) * texel;
                    for (int stepIdx = 1; stepIdx <= 3; stepIdx++) {
                        float dist = float(stepIdx) * 7.5;
                        float falloff = exp(-float(stepIdx) * 0.65);
                        vec4 sp = texture2D(uSceneTex, clamp(vUv + dir * dist, 0.0, 1.0));
                        vec4 sn = texture2D(uSceneTex, clamp(vUv - dir * dist, 0.0, 1.0));
                        star += (decodeHDR(sp.rgb) * sp.a * sp.a + decodeHDR(sn.rgb) * sn.a * sn.a) * falloff;
                    }
                }
                star *= 0.055;

                vec3 finalHDR = hdr + bloom + star;
                // Gentle natural optical vignette
                finalHDR *= (1.0 - 0.14 * r2);

                vec3 ldr = acesFilmic(finalHDR);
                // Ultra-fine photographic film grain (eliminates digital gradient banding)
                float g = (grainHash(gl_FragCoord.xy + fract(uTime) * 113.0) - 0.5) * 0.012;
                gl_FragColor = vec4(clamp(ldr + vec3(g), 0.0, 1.0), 1.0);
            }
        """

        /**
         * MODE 0: SUNLIT CAUSTICS SANDBOX
         * Crisp Jacobian spectral caustics + real ray-traced glass prisms, two-sphere lenses,
         * and 14-plane crystals on honed travertine limestone or animated shallow sunlit water.
         */
        private const val SUNLIT_CAUSTICS_FRAG = """
            uniform vec3 uLightDir;
            uniform float uIsWater;
            uniform int uBodyCount;
            uniform int uSelectedIdx;
            uniform vec4 uBodies[8];
            uniform float uBodyKinds[8];

            bool hitPrismLocal(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);
                vec4 planes[5];
                planes[0] = vec4(0.0, -1.0, 0.0, 0.0);
                planes[1] = vec4(0.866025, 0.5, 0.0, 0.48);
                planes[2] = vec4(-0.866025, 0.5, 0.0, 0.48);
                planes[3] = vec4(0.0, 0.0, 1.0, 0.72);
                planes[4] = vec4(0.0, 0.0, -1.0, 0.72);
                for (int i = 0; i < 5; i++) {
                    vec3 pn = planes[i].xyz;
                    float pd = planes[i].w;
                    float denom = dot(rd, pn);
                    float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-5) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            bool hitLensLocal(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                float R = 1.18;
                vec3 c1 = vec3(0.0, 0.18 - 0.98, 0.0);
                vec3 c2 = vec3(0.0, 0.18 + 0.98, 0.0);
                vec3 oc1 = ro - c1;
                float b1 = dot(oc1, rd);
                float d1 = b1 * b1 - (dot(oc1, oc1) - R * R);
                if (d1 < 0.0) return false;
                float s1 = sqrt(d1);
                float a1 = -b1 - s1, e1 = -b1 + s1;
                vec3 oc2 = ro - c2;
                float b2 = dot(oc2, rd);
                float d2 = b2 * b2 - (dot(oc2, oc2) - R * R);
                if (d2 < 0.0) return false;
                float s2 = sqrt(d2);
                float a2 = -b2 - s2, e2 = -b2 + s2;
                t0 = max(a1, a2);
                t1 = min(e1, e2);
                if (t0 >= t1 || t1 <= 0.0) return false;
                n0 = normalize((ro + rd * t0) - (a1 > a2 ? c1 : c2));
                n1 = normalize((ro + rd * t1) - (e1 < e2 ? c1 : c2));
                return true;
            }

            bool hitCrystalLocal(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);
                vec3 r = ro - vec3(0.0, 0.44, 0.0);
                for (int i = 0; i < 14; i++) {
                    vec3 pn; float pd;
                    if (i == 0) { pn = vec3(0.0, 1.0, 0.0); pd = 0.34; }
                    else if (i == 1) { pn = vec3(0.0, -1.0, 0.0); pd = 0.44; }
                    else if (i < 8) {
                        float a = float(i - 2) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.65, 0.76, sin(a) * 0.65));
                        pd = 0.44;
                    } else {
                        float a = (float(i - 8) + 0.5) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.80, -0.60, sin(a) * 0.80));
                        pd = 0.45;
                    }
                    float denom = dot(rd, pn);
                    float dist = pd - dot(r, pn);
                    if (abs(denom) < 1e-5) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            bool hitBodyLocal(int kind, vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                if (kind == 0) return hitPrismLocal(ro, rd, t0, t1, n0, n1);
                if (kind == 1) return hitLensLocal(ro, rd, t0, t1, n0, n1);
                return hitCrystalLocal(ro, rd, t0, t1, n0, n1);
            }

            // Razor-sharp Jacobian-focused GPU spectral caustics + real ray-traced glass shadows
            void evalTableCaustics(vec2 xz, vec3 L, out vec3 causticRGB, out float shadowFactor) {
                causticRGB = vec3(0.0);
                shadowFactor = 1.0;
                float elev = max(0.24, L.y);
                vec2 sunShift = -L.xz / elev;
                vec3 pWorld = vec3(xz.x, 0.005, xz.y);

                for (int i = 0; i < 8; i++) {
                    if (i >= uBodyCount) break;
                    vec4 b = uBodies[i];
                    int kind = int(uBodyKinds[i] + 0.5);
                    float sc = max(0.35, b.w);

                    // Real shadow ray against each optical body + crisp grounded contact AO right under the base
                    vec3 roS = (pWorld - vec3(b.x, 0.0, b.z)) / sc;
                    roS.xz = rot2(b.z) * roS.xz;
                    vec3 rdS = L; rdS.xz = rot2(b.z) * rdS.xz;
                    float st0, st1; vec3 sn0, sn1;
                    if (hitBodyLocal(kind, roS, rdS, st0, st1, sn0, sn1) && st1 > 0.0) {
                        shadowFactor *= 0.58;
                    }
                    vec2 relAO = rot2(b.z) * ((xz - b.xy) / sc);
                    float footD = (kind == 0)
                        ? length(max(abs(relAO) - vec2(0.46, 0.70), vec2(0.0)))
                        : max(0.0, length(relAO) - 0.52);
                    shadowFactor *= mix(0.45, 1.0, smoothstep(0.0, 0.24, footD));

                    vec2 rel = (xz - b.xy) / sc;
                    vec2 local = rot2(b.z) * rel;

                    if (kind == 0) {
                        // PRISM: razor-sharp Jacobian spectral rainbow ribbon with crisp caustic borders
                        vec2 lLoc = rot2(b.z) * L.xz;
                        float sideSign = (lLoc.x >= 0.0) ? -1.0 : 1.0;
                        float along = local.y;
                        float inLen = smoothstep(0.80, 0.68, abs(along));
                        if (inLen > 0.001) {
                            float baseOff = sideSign * (0.76 + abs(lLoc.x) * 0.62) + (rot2(b.z) * sunShift).x * 0.42;
                            for (int w = 0; w < 7; w++) {
                                float off = baseOff + sideSign * spectralOffset(w) * 0.26;
                                float d = abs(local.x - off);
                                // Sharp caustic filament (Lorentzian cusp)
                                float cusp = 0.0055 / (0.0038 + d * d);
                                float endEdge = 1.0 + 0.6 * exp(-pow(abs(along) - 0.66, 2.0) * 65.0);
                                causticRGB += spectralWeight(w) * cusp * inLen * endEdge * 1.15;
                            }
                        }
                    } else if (kind == 1) {
                        // BICONVEX LENS: intense focal caustic core + sharp chromatic aberration ring
                        vec2 focus = b.xy + sunShift * 0.64 * sc;
                        float r = length(xz - focus) / sc;
                        float core = 0.018 / (0.006 + r * r);
                        causticRGB += vec3(1.0, 0.98, 0.92) * core * 0.95;
                        for (int w = 0; w < 7; w++) {
                            float ringR = 0.25 + spectralOffset(w) * 0.07;
                            float dr = abs(r - ringR);
                            float ring = 0.0042 / (0.0025 + dr * dr);
                            causticRGB += spectralWeight(w) * ring * 0.95;
                        }
                    } else {
                        // FACETED CRYSTAL: crisp 6-fold star caustic filaments
                        vec2 center = b.xy + sunShift * 0.46 * sc;
                        vec2 dVec = (xz - center) / sc;
                        float r = length(dVec);
                        float ang = atan(dVec.y, dVec.x) - b.z;
                        float star = pow(0.5 + 0.5 * cos(ang * 6.0), 5.0);
                        for (int w = 0; w < 7; w++) {
                            float targetR = 0.50 + star * 0.38 + spectralOffset(w) * 0.085;
                            float dr = abs(r - targetR);
                            float arc = (0.0038 / (0.0024 + dr * dr)) * (0.45 + 1.55 * star);
                            causticRGB += spectralWeight(w) * arc * 1.05;
                        }
                    }
                }
            }

            // 8-octave rotated directional capillary + gravity wave heightfield + object meniscus ripples
            float waterHeight(vec2 p, float t) {
                float h = 0.0;
                float amp = 0.022;
                float freq = 2.15;
                mat2 m = mat2(0.80, -0.60, 0.60, 0.80);
                vec2 q = p;
                for (int i = 0; i < 6; i++) {
                    float phase = t * (1.35 + float(i) * 0.38);
                    float w1 = sin(q.x * freq + phase + 0.55 * sin(q.y * freq * 0.7 - phase * 0.6));
                    float w2 = cos(q.y * freq * 1.13 - phase * 0.85 + 0.45 * cos(q.x * freq * 0.8 + phase * 0.5));
                    // Slightly sharpened Trochoidal wave crests
                    h += amp * (w1 * 0.6 + w2 * 0.4 + 0.18 * (w1 * w1 - 0.5));
                    q = m * q;
                    freq *= 1.52;
                    amp *= 0.54;
                }
                // Delicate concentric capillary ripples radiating from optical bodies resting in the pool
                for (int i = 0; i < 4; i++) {
                    if (i >= uBodyCount) break;
                    vec4 b = uBodies[i];
                    float d = length(p - b.xy);
                    float ring = sin(d * 18.0 - t * 3.2) * exp(-d * 1.85) * 0.0085;
                    h += ring;
                }
                return h;
            }

            vec3 waterNormal(vec2 p, float t) {
                float e = 0.018;
                float hL = waterHeight(p - vec2(e, 0.0), t);
                float hR = waterHeight(p + vec2(e, 0.0), t);
                float hD = waterHeight(p - vec2(0.0, e), t);
                float hU = waterHeight(p + vec2(0.0, e), t);
                return normalize(vec3(hL - hR, 2.0 * e, hD - hU));
            }

            // Physically derived Jacobian wave-focusing caustics on the submerged pool bed!
            // Traces refracted sun rays from 3 neighboring water surface points and computes area compression.
            vec3 physicalPoolCaustics(vec2 bedXZ, vec3 L, float depth, float t) {
                // Back-project from bed point to approximate water surface entry point
                vec2 surfXZ = bedXZ + L.xz / max(0.28, L.y) * depth;
                float eps = 0.032;
                vec3 nC = waterNormal(surfXZ, t);
                vec3 nX = waterNormal(surfXZ + vec2(eps, 0.0), t);
                vec3 nZ = waterNormal(surfXZ + vec2(0.0, eps), t);

                // Evaluate 3 chromatic wavelengths (water dispersion nR=1.329, nG=1.334, nB=1.342)
                vec3 caustic = vec3(0.0);
                for (int ch = 0; ch < 3; ch++) {
                    float invEta = (ch == 0) ? (1.0 / 1.326) : ((ch == 1) ? (1.0 / 1.334) : (1.0 / 1.345));
                    vec3 rC = refract(-L, nC, invEta);
                    vec3 rX = refract(-L, nX, invEta);
                    vec3 rZ = refract(-L, nZ, invEta);

                    vec2 pC = surfXZ + rC.xz * (depth / max(0.22, -rC.y));
                    vec2 pX = (surfXZ + vec2(eps, 0.0)) + rX.xz * (depth / max(0.22, -rX.y));
                    vec2 pZ = (surfXZ + vec2(0.0, eps)) + rZ.xz * (depth / max(0.22, -rZ.y));

                    vec2 dX = (pX - pC) / eps;
                    vec2 dZ = (pZ - pC) / eps;
                    // Jacobian determinant = ratio of refracted area on bed to original surface area
                    float jac = abs(dX.x * dZ.y - dX.y * dZ.x);
                    // Inverse Jacobian = physical photon density (bright crisp caustic filaments!)
                    float intensity = clamp(0.62 / max(0.11, jac * jac), 0.0, 5.2);
                    // Suppress flat ambient (< 1.0) so dark troughs contrast sharply with blazing filaments
                    intensity = max(0.0, intensity - 0.55);
                    if (ch == 0) caustic.r = intensity;
                    else if (ch == 1) caustic.g = intensity;
                    else caustic.b = intensity;
                }
                return caustic;
            }

            vec3 shadeTableSurface(vec2 xz, vec3 L, vec3 V, float hitDist) {
                float tableFade = smoothstep(8.5, 2.4, length(xz));
                float ndl = max(0.18, L.y);

                vec3 col;
                if (uIsWater > 0.5) {
                    // REAL PHYSICAL SHALLOW SUNLIT POOL:
                    // 1) True 6-octave wave normal + concentric ripples
                    vec3 wn = waterNormal(xz, uTime);
                    float depth = 0.62;

                    // 2) True Snell's law refraction of camera ray onto submerged pool floor!
                    vec3 refrV = refract(-V, wn, 1.0 / 1.333);
                    float underwaterDist = depth / max(0.25, -refrV.y);
                    vec2 bedXZ = xz + refrV.xz * underwaterDist;

                    // 3) Evaluate prism/lens/crystal caustics & shadows on the submerged bed
                    vec3 bodyCausticRGB;
                    float shadow;
                    evalTableCaustics(bedXZ, L, bodyCausticRGB, shadow);

                    // 4) Textured sunlit limestone pool tiles on the submerged bed
                    float veins = fbm(bedXZ * vec2(1.5, 3.2) + vec2(fbm(bedXZ * 2.1) * 1.3));
                    float micro = vnoise(bedXZ * 28.0);
                    vec2 tileG = abs(fract(bedXZ * 0.65 + 0.5) - 0.5);
                    float grout = smoothstep(0.478, 0.494, max(tileG.x, tileG.y));
                    vec3 bedAlbedo = mix(vec3(0.76, 0.78, 0.76), vec3(0.92, 0.91, 0.87), veins) * (0.96 + 0.06 * micro);
                    bedAlbedo *= (1.0 - 0.22 * grout);

                    // 5) Real Jacobian wave-curvature swimming-pool caustics (with subtle R/G/B dispersion!)
                    vec3 poolCaustics = physicalPoolCaustics(bedXZ, L, depth, uTime);

                    vec3 bedLit = bedAlbedo * (0.42 + 0.62 * ndl + poolCaustics * 0.72) * shadow + bodyCausticRGB * 1.25;

                    // 6) Real Beer-Lambert water volume absorption (red absorbs faster -> authentic crystal turquoise!)
                    vec3 absorption = exp(-vec3(0.44, 0.12, 0.065) * underwaterDist * 1.35);
                    vec3 underwaterCol = bedLit * absorption;

                    // 7) Exact Fresnel sky reflection + razor-sharp GGX sun glitter on wavelets
                    float F = fresnelSchlick(max(0.0, dot(wn, V)), 1.333);
                    vec3 skyRefl = sampleHDR(reflect(-V, wn), 3, L, 0.035);
                    vec3 H = normalize(L + V);
                    float glitter = pow(max(0.0, dot(wn, H)), 640.0) * 14.0 + pow(max(0.0, dot(wn, H)), 64.0) * 0.45;

                    col = mix(underwaterCol, skyRefl, clamp(F * 1.05, 0.0, 0.96)) + vec3(1.0, 0.97, 0.90) * glitter;
                } else {
                    vec3 causticRGB;
                    float shadow;
                    evalTableCaustics(xz, L, causticRGB, shadow);

                    float veins = fbm(xz * vec2(1.4, 3.4) + vec2(fbm(xz * 2.2) * 1.4));
                    float micro = vnoise(xz * 32.0);
                    vec2 slabG = abs(fract(xz * 0.35 + 0.5) - 0.5);
                    float seam = smoothstep(0.486, 0.497, max(slabG.x, slabG.y));
                    vec3 travertine = mix(vec3(0.84, 0.80, 0.74), vec3(0.96, 0.94, 0.89), veins) * (0.97 + 0.04 * micro);
                    travertine *= (1.0 - 0.14 * seam);

                    vec3 lit = travertine * (0.54 + 0.56 * ndl) * shadow + causticRGB * 1.25;
                    vec3 H = normalize(L + V);
                    float sheen = pow(max(0.0, H.y), 64.0) * 0.18;
                    col = lit + vec3(1.0, 0.96, 0.88) * sheen;
                }

                vec3 horizon = sampleHDR(vec3(-V.x, 0.04, -V.z), 3, L, 0.42);
                return mix(horizon, col, clamp(tableFade + 0.25, 0.0, 1.0));
            }

            vec3 shadeOpticalBody(vec4 b, int kind, bool isSelected, vec3 roWorld, vec3 rdWorld, float tEnter, vec3 nEnterWorld, vec3 L) {
                float sc = max(0.35, b.w);
                float baseIor = (kind == 2) ? 2.417 : ((kind == 0) ? 1.64 : 1.52);
                float dispStrength = (kind == 2) ? 0.085 : ((kind == 0) ? 0.060 : 0.028);

                vec3 V = -rdWorld;
                vec3 pHit = roWorld + rdWorld * tEnter;
                float F = fresnelSchlick(max(0.0, dot(nEnterWorld, V)), baseIor);
                vec3 reflCol = sampleHDR(reflect(rdWorld, nEnterWorld), 3, L, 0.015);

                vec3 roLoc = (roWorld - vec3(b.x, 0.0, b.z)) / sc;
                roLoc.xz = rot2(b.z) * roLoc.xz;
                vec3 rdLoc = rdWorld;
                rdLoc.xz = rot2(b.z) * rdLoc.xz;
                vec3 nLoc = nEnterWorld;
                nLoc.xz = rot2(b.z) * nLoc.xz;
                vec3 pLoc = roLoc + rdLoc * (tEnter / sc);

                vec3 refrAccum = vec3(0.0);
                for (int w = 0; w < 7; w++) {
                    float iorW = baseIor + spectralOffset(w) * dispStrength;
                    vec3 dirIn = refract(rdLoc, nLoc, 1.0 / iorW);
                    if (length(dirIn) < 0.001) dirIn = reflect(rdLoc, nLoc);
                    vec3 curO = pLoc + dirIn * 0.002;
                    vec3 curD = normalize(dirIn);
                    float pathLen = 0.0;
                    vec3 exitDirWorld = rdWorld;
                    vec3 exitPosWorld = pHit;

                    for (int bounce = 0; bounce < 5; bounce++) {
                        float t0, t1; vec3 nn0, nn1;
                        if (!hitBodyLocal(kind, curO, curD, t0, t1, nn0, nn1)) break;
                        float stepT = max(0.002, t1);
                        pathLen += stepT;
                        vec3 hitP = curO + curD * stepT;
                        vec3 outN = -nn1;
                        vec3 outD = refract(curD, outN, iorW);
                        if (length(outD) < 0.001) {
                            curD = reflect(curD, outN);
                            curO = hitP + curD * 0.002;
                        } else {
                            exitDirWorld = outD;
                            exitDirWorld.xz = rot2(-b.z) * exitDirWorld.xz;
                            exitPosWorld = hitP * sc;
                            exitPosWorld.xz = rot2(-b.z) * exitPosWorld.xz;
                            exitPosWorld += vec3(b.x, 0.0, b.z);
                            break;
                        }
                    }

                    vec3 sampleCol;
                    if (exitDirWorld.y < -0.01) {
                        float tFloor = -exitPosWorld.y / exitDirWorld.y;
                        vec2 hitXZ = exitPosWorld.xz + exitDirWorld.xz * clamp(tFloor, 0.0, 12.0);
                        sampleCol = shadeTableSurface(hitXZ, L, -exitDirWorld, tFloor);
                    } else {
                        sampleCol = sampleHDR(exitDirWorld, 3, L, 0.015);
                    }
                    vec3 absorb = exp(-vec3(0.04, 0.015, 0.008) * pathLen);
                    refrAccum += spectralWeight(w) * sampleCol * absorb;
                }

                vec3 H = normalize(L + V);
                float glint = pow(max(0.0, dot(nEnterWorld, H)), 320.0) * 5.5;
                vec3 col = mix(refrAccum, reflCol, clamp(F * 1.12, 0.0, 1.0)) + vec3(1.0, 0.97, 0.90) * glint;
                if (isSelected) {
                    float rim = pow(1.0 - max(0.0, dot(nEnterWorld, V)), 3.0);
                    col += vec3(0.25, 0.55, 1.0) * rim * 0.45;
                }
                return col;
            }

            void main() {
                vec3 camR, camU, camF;
                vec3 rd = getCameraRay(camR, camU, camF);
                vec3 ro = uCamPos;
                vec3 L = normalize(uLightDir);

                float bestT = 1e5;
                int hitIdx = -1;
                vec4 hitBody = vec4(0.0);
                int hitKind = 0;
                vec3 hitNormal = vec3(0.0, 1.0, 0.0);

                for (int i = 0; i < 8; i++) {
                    if (i >= uBodyCount) break;
                    vec4 b = uBodies[i];
                    int kind = int(uBodyKinds[i] + 0.5);
                    float sc = max(0.35, b.w);

                    vec3 roLoc = (ro - vec3(b.x, 0.0, b.z)) / sc;
                    roLoc.xz = rot2(b.z) * roLoc.xz;
                    vec3 rdLoc = rd;
                    rdLoc.xz = rot2(b.z) * rdLoc.xz;

                    float t0, t1; vec3 n0, n1;
                    if (hitBodyLocal(kind, roLoc, rdLoc, t0, t1, n0, n1)) {
                        float tWorld = t0 * sc;
                        if (tWorld > 0.05 && tWorld < bestT) {
                            bestT = tWorld;
                            hitIdx = i;
                            hitBody = b;
                            hitKind = kind;
                            hitNormal = n0;
                            hitNormal.xz = rot2(-b.z) * hitNormal.xz;
                        }
                    }
                }

                float tPlane = (rd.y < -1e-4) ? (-ro.y / rd.y) : 1e5;
                vec3 col;
                if (hitIdx >= 0 && bestT < tPlane) {
                    col = shadeOpticalBody(hitBody, hitKind, hitIdx == uSelectedIdx, ro, rd, bestT, normalize(hitNormal), L);
                } else if (tPlane < 45.0) {
                    vec3 hitP = ro + rd * tPlane;
                    col = shadeTableSurface(hitP.xz, L, -rd, tPlane);
                } else {
                    col = sampleHDR(rd, 3, L, 0.20);
                }

                // Glowing sun orb handle
                vec3 sunPos = L * 4.4;
                vec3 oc = ro - sunPos;
                float bSun = dot(oc, rd);
                float disc = bSun * bSun - (dot(oc, oc) - 0.18 * 0.18);
                if (disc > 0.0 && -bSun > 0.0) {
                    col = mix(col, vec3(6.5, 5.8, 4.4), 0.94);
                }

                gl_FragColor = encodeHDR(col);
            }
        """

        /**
         * MODE 1: LIVE GEM CUTTER (2x2 SSAA + 42 live cut planes + 7-band Cauchy dispersion)
         */
        private const val LIVE_GEM_CUTTER_FRAG = """
            uniform vec3 uLightDir;
            uniform float uGemYaw;
            uniform float uWake;
            uniform float uCuts;
            uniform int uPlaneCount;
            uniform vec4 uPlanes[42];

            bool intersectLiveGem(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0);
                n1 = vec3(0.0, -1.0, 0.0);
                for (int i = 0; i < 42; i++) {
                    if (i >= uPlaneCount) break;
                    vec3 pn = uPlanes[i].xyz;
                    float pd = uPlanes[i].w;
                    float denom = dot(rd, pn);
                    float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            vec3 traceGemPixel(vec3 ro, vec3 rd, vec3 L) {
                vec3 roG = ro; roG.xz = rot2(-uGemYaw) * roG.xz;
                vec3 rdG = rd; rdG.xz = rot2(-uGemYaw) * rdG.xz;
                vec3 LG = L;   LG.xz = rot2(-uGemYaw) * LG.xz;

                float t0, t1; vec3 n0, n1;
                bool hitGem = intersectLiveGem(roG, rdG, t0, t1, n0, n1) && t0 > 0.05;
                float tPed = (rd.y < -1e-4) ? ((-1.15 - ro.y) / rd.y) : 1e5;

                if (hitGem && t0 < tPed) {
                    vec3 pHit = roG + rdG * t0;
                    vec3 V = -rdG;

                    float wake = clamp(uWake, 0.0, 1.0);
                    float roughness = mix(0.46, 0.012, wake);
                    float baseIor = mix(1.48, 2.417, wake);
                    float dispSpan = mix(0.012, 0.105, wake);

                    vec3 frostedN = normalize(n0 + (vec3(
                        vnoise(pHit.xy * 18.0 + pHit.z * 9.0),
                        vnoise(pHit.yz * 18.0 + pHit.x * 9.0),
                        vnoise(pHit.zx * 18.0 + pHit.y * 9.0)
                    ) - 0.5) * roughness * 0.42);

                    float F = fresnelSchlick(max(0.0, dot(frostedN, V)), baseIor);
                    vec3 reflDirW = reflect(rdG, frostedN);
                    reflDirW.xz = rot2(uGemYaw) * reflDirW.xz;
                    vec3 envRefl = sampleHDR(reflDirW, 0, L, roughness * 0.80);

                    vec3 refrAccum = vec3(0.0);
                    for (int w = 0; w < 7; w++) {
                        float iorW = baseIor + spectralOffset(w) * dispSpan;
                        vec3 dirIn = refract(rdG, frostedN, 1.0 / iorW);
                        if (length(dirIn) < 0.001) dirIn = reflect(rdG, frostedN);
                        vec3 curO = pHit + dirIn * 0.002;
                        vec3 curD = normalize(dirIn);
                        float pathLen = 0.0;
                        int tirBounces = 0;
                        vec3 exitDirW = rd;

                        for (int b = 0; b < 6; b++) {
                            float bt0, bt1; vec3 bn0, bn1;
                            if (!intersectLiveGem(curO, curD, bt0, bt1, bn0, bn1)) break;
                            float stepT = max(0.002, bt1);
                            pathLen += stepT;
                            vec3 bp = curO + curD * stepT;
                            vec3 outN = -bn1;
                            vec3 outD = refract(curD, outN, iorW);
                            if (length(outD) < 0.001) {
                                tirBounces++;
                                curD = reflect(curD, outN);
                                curO = bp + curD * 0.002;
                            } else {
                                exitDirW = outD;
                                exitDirW.xz = rot2(uGemYaw) * exitDirW.xz;
                                break;
                            }
                        }

                        vec3 envOut = sampleHDR(exitDirW, 0, L, roughness * 0.60);
                        vec3 cloudyMilk = vec3(0.74, 0.78, 0.82) * (0.42 + 0.58 * max(0.0, dot(n0, LG)));
                        vec3 clearRay = envOut * exp(-vec3(0.025, 0.018, 0.012) * pathLen);
                        clearRay *= (1.0 + float(tirBounces) * 0.28 * wake);
                        vec3 bandCol = mix(cloudyMilk, clearRay, 0.20 + 0.80 * wake);
                        refrAccum += spectralWeight(w) * bandCol;
                    }

                    vec3 H = normalize(LG + V);
                    float specPow = mix(18.0, 380.0, wake);
                    float glint = pow(max(0.0, dot(frostedN, H)), specPow) * mix(0.35, 6.8, wake);
                    return mix(refrAccum, envRefl, clamp(F * 1.15, 0.0, 1.0)) + vec3(1.0, 0.97, 0.90) * glint;
                } else if (tPed < 30.0) {
                    vec3 hp = ro + rd * tPed;
                    float r = length(hp.xz);
                    float stone = fbm(hp.xz * 2.5);
                    vec3 base = mix(vec3(0.82, 0.79, 0.74), vec3(0.92, 0.90, 0.85), stone);
                    float contactSh = mix(0.38, 1.0, smoothstep(0.22, 1.35, r));
                    float fireAng = atan(hp.z, hp.x) - uGemYaw;
                    float fireSpot = pow(0.5 + 0.5 * cos(fireAng * 8.0), 8.0) * exp(-pow(r - 1.15, 2.0) * 7.5) * uWake;
                    vec3 fireCol = (0.5 + 0.5 * cos(fireAng * 3.0 + vec3(0.0, 2.1, 4.2))) * fireSpot * 1.65;
                    vec3 col = base * contactSh + fireCol;
                    vec3 bg = sampleHDR(rd, 0, L, 0.65);
                    return mix(bg, col, smoothstep(7.5, 2.4, r));
                }
                return sampleHDR(rd, 0, L, 0.65);
            }

            void main() {
                vec3 camR, camU, camF;
                vec3 L = normalize(uLightDir);
                vec3 rdCenter = getCameraRay(camR, camU, camF);
                // 2x2 SSAA when inside gem bounding sphere for razor-sharp photographic facets
                float b = dot(uCamPos, rdCenter);
                bool nearGem = (b * b - (dot(uCamPos, uCamPos) - 1.45 * 1.45)) > 0.0;
                vec3 col;
                if (nearGem) {
                    col = 0.25 * (
                        traceGemPixel(uCamPos, getCameraRayOffset(vec2(-0.25, -0.25), camR, camU, camF), L) +
                        traceGemPixel(uCamPos, getCameraRayOffset(vec2( 0.25, -0.25), camR, camU, camF), L) +
                        traceGemPixel(uCamPos, getCameraRayOffset(vec2(-0.25,  0.25), camR, camU, camF), L) +
                        traceGemPixel(uCamPos, getCameraRayOffset(vec2( 0.25,  0.25), camR, camU, camF), L)
                    );
                } else {
                    col = traceGemPixel(uCamPos, rdCenter, L);
                }
                gl_FragColor = encodeHDR(col);
            }
        """

        /**
         * MODE 2: OPTICAL PUZZLE
         * True ray-traced physical optical bench on dark honed architectural slate:
         * - Mirrors reflect the ACTUAL slate floor, tiles, and laser beams (no fake skybox)
         * - Dispersive diamonds & splitters perform real internal refraction/TIR of the actual bench & beams
         * - Machined anodized-titanium emitter & target sockets with recessed glowing glass lenses
         * - Grounded contact AO shadows under every component + tightly collimated optical laser beams
         */
        private const val OPTICAL_PUZZLE_FRAG = """
            uniform float uRoomLum;
            uniform vec2 uEmitter;
            uniform int uElemCount;
            uniform int uSelectedIdx;
            uniform vec4 uElements[8];
            uniform int uTargetCount;
            uniform vec4 uTargets[6];
            uniform vec3 uTargetColors[6];
            uniform int uBeamCount;
            uniform vec4 uBeams[24];
            uniform vec4 uBeamColors[24];

            float distToSegment2D(vec2 p, vec2 a, vec2 b) {
                vec2 pa = p - a, ba = b - a;
                float h = clamp(dot(pa, ba) / max(1e-5, dot(ba, ba)), 0.0, 1.0);
                return length(pa - ba * h);
            }

            bool hitBoxLocal(vec3 ro, vec3 rd, vec3 halfExt, out float t0, out vec3 n0) {
                vec3 m = 1.0 / rd;
                vec3 n = m * ro;
                vec3 k = abs(m) * halfExt;
                vec3 t1 = -n - k;
                vec3 t2 = -n + k;
                t0 = max(max(t1.x, t1.y), t1.z);
                float tFar = min(min(t2.x, t2.y), t2.z);
                if (t0 > tFar || tFar < 0.0) return false;
                n0 = -sign(rd) * step(t1.yzx, t1.xyz) * step(t1.zxy, t1.xyz);
                return true;
            }

            bool hitCylinderY(vec3 ro, vec3 rd, float r, float halfH, out float t0, out vec3 n0) {
                float a = rd.x * rd.x + rd.z * rd.z;
                float b = ro.x * rd.x + ro.z * rd.z;
                float c = ro.x * ro.x + ro.z * ro.z - r * r;
                float disc = b * b - a * c;
                if (disc < 0.0) return false;
                float s = sqrt(disc);
                float tc0 = (-b - s) / max(1e-6, a);
                float tc1 = (-b + s) / max(1e-6, a);
                float ty0 = (-halfH - ro.y) / (abs(rd.y) < 1e-6 ? 1e-6 : rd.y);
                float ty1 = ( halfH - ro.y) / (abs(rd.y) < 1e-6 ? 1e-6 : rd.y);
                float tMinY = min(ty0, ty1);
                float tMaxY = max(ty0, ty1);
                t0 = max(tc0, tMinY);
                float tFar = min(tc1, tMaxY);
                if (t0 > tFar || tFar < 0.0) return false;
                vec3 p = ro + rd * t0;
                if (tMinY > tc0) n0 = vec3(0.0, sign(p.y), 0.0);
                else n0 = normalize(vec3(p.x, 0.0, p.z));
                return true;
            }

            bool hitFacetedDiamond(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);
                for (int i = 0; i < 14; i++) {
                    vec3 pn; float pd;
                    if (i == 0) { pn = vec3(0.0, 1.0, 0.0); pd = 0.24; }
                    else if (i == 1) { pn = vec3(0.0, -1.0, 0.0); pd = 0.38; }
                    else if (i < 8) {
                        float a = float(i - 2) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.62, 0.78, sin(a) * 0.62));
                        pd = 0.42;
                    } else {
                        float a = (float(i - 8) + 0.5) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.80, -0.60, sin(a) * 0.80));
                        pd = 0.42;
                    }
                    float denom = dot(rd, pn);
                    float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-5) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            // Minimalist dark studio ceiling/room lighting for specular reflections (neutral architectural light strips, NO pink neon!)
            vec3 sampleBenchCeiling(vec3 d) {
                vec3 dir = normalize(d);
                float strip1 = smoothstep(0.18, 0.06, abs(dir.x - 0.15)) * smoothstep(0.45, 0.62, dir.y);
                float strip2 = smoothstep(0.22, 0.08, abs(dir.z + 0.25)) * smoothstep(0.55, 0.72, dir.y);
                vec3 ambient = vec3(0.035, 0.042, 0.055) + vec3(0.14, 0.16, 0.19) * uRoomLum;
                return ambient + vec3(2.4, 2.5, 2.7) * (strip1 * 0.85 + strip2 * 0.65) * (0.45 + 0.85 * uRoomLum);
            }

            // Shade the honed dark architectural slate floor with real contact AO shadows & glossy beam reflections
            vec3 shadeBenchFloor(vec2 xz, vec3 V, bool includeRing) {
                float grain = fbm(xz * 2.6);
                float micro = vnoise(xz * 22.0);
                vec3 slate = mix(vec3(0.032, 0.036, 0.044), vec3(0.068, 0.074, 0.086), grain) * (0.94 + 0.12 * micro);
                vec2 grid = abs(fract(xz * 0.5 + 0.5) - 0.5);
                float seam = smoothstep(0.482, 0.496, max(grid.x, grid.y));
                slate *= (1.0 - 0.55 * seam);

                // Grounded contact ambient occlusion under emitter, every element, and every target
                float ao = 1.0;
                ao *= mix(0.18, 1.0, smoothstep(0.32, 0.88, length(xz - uEmitter)));
                for (int i = 0; i < 8; i++) {
                    if (i >= uElemCount) break;
                    vec4 el = uElements[i];
                    vec2 rel = rot2(-el.z) * (xz - el.xy);
                    int kind = int(el.w + 0.5);
                    float dFoot = (kind == 2) ? length(rel) : length(max(abs(rel) - vec2(0.70, 0.08), vec2(0.0)));
                    ao *= mix(0.16, 1.0, smoothstep(0.04, 0.55, dFoot));
                }
                for (int i = 0; i < 6; i++) {
                    if (i >= uTargetCount) break;
                    vec4 tg = uTargets[i];
                    ao *= mix(0.18, 1.0, smoothstep(tg.z * 0.72, tg.z * 1.45, length(xz - tg.xy)));
                }

                // Overhead soft studio key + warm room illumination as puzzle locks in
                vec3 lit = slate * ao * (0.62 + 2.4 * uRoomLum);
                // Subtle glossy ceiling reflection on honed slate
                float F = fresnelSchlick(max(0.0, V.y), 1.42);
                lit += sampleBenchCeiling(reflect(-V, vec3(0.0, 1.0, 0.0))) * F * ao * 0.35;

                // Tight, realistic glossy floor reflection & subtle scatter from every active laser beam
                for (int i = 0; i < 24; i++) {
                    if (i >= uBeamCount) break;
                    vec4 seg = uBeams[i];
                    vec4 bCol = uBeamColors[i];
                    float d = distToSegment2D(xz, seg.xy, seg.zw);
                    float sharpRefl = exp(-d * d * 42.0) * 0.55;
                    float softSpill = exp(-d * 2.6) * 0.14;
                    lit += bCol.rgb * (sharpRefl + softSpill) * bCol.a * (0.45 + 0.55 * ao);
                }

                // Target light pools & crisp recessed metallic floor bezel
                for (int i = 0; i < 6; i++) {
                    if (i >= uTargetCount) break;
                    vec4 tg = uTargets[i];
                    float d = length(xz - tg.xy);
                    float power = mix(0.18, 2.2, tg.w);
                    lit += uTargetColors[i] * exp(-d * d * 0.9) * power;
                    float ring = exp(-pow(abs(d - tg.z * 1.08), 2.0) * 650.0);
                    lit += uTargetColors[i] * ring * mix(0.55, 2.6, tg.w);
                }

                // Subtle thin precision protractor ring around selected rotatable element
                if (includeRing) {
                    for (int i = 0; i < 8; i++) {
                        if (i >= uElemCount) break;
                        if (i == uSelectedIdx) {
                            float ds = length(xz - uElements[i].xy);
                            float thinRing = exp(-pow(abs(ds - 0.92), 2.0) * 750.0);
                            lit += vec3(0.55, 0.82, 1.0) * thinRing * 0.85;
                        }
                    }
                }

                return lit * smoothstep(14.5, 5.8, length(xz));
            }

            // Sample environment seen by a secondary reflected or refracted ray inside the puzzle chamber
            vec3 sampleBenchEnv(vec3 ro, vec3 rd) {
                if (rd.y < -0.01) {
                    float t = -ro.y / rd.y;
                    vec2 hitXZ = ro.xz + rd.xz * clamp(t, 0.0, 14.0);
                    return shadeBenchFloor(hitXZ, -rd, false);
                }
                return sampleBenchCeiling(rd);
            }

            void main() {
                vec3 camR, camU, camF;
                vec3 rd = getCameraRay(camR, camU, camF);
                vec3 ro = uCamPos;

                float bestT = 1e5;
                int hitType = 0;
                int hitIdx = -1;
                vec4 hitElem = vec4(0.0);
                vec4 hitTarg = vec4(0.0);
                vec3 hitTargCol = vec3(1.0);
                vec3 hitN = vec3(0.0, 1.0, 0.0);
                vec3 hitRoL = vec3(0.0);
                vec3 hitRdL = vec3(0.0);
                vec3 hitNLoc = vec3(0.0);

                if (rd.y < -1e-4) {
                    float tf = -ro.y / rd.y;
                    if (tf > 0.1 && tf < 45.0) { bestT = tf; hitType = 1; hitN = vec3(0.0, 1.0, 0.0); }
                }

                // Machined emitter cylinder
                {
                    float tb; vec3 nb;
                    if (hitCylinderY(ro - vec3(uEmitter.x, 0.34, uEmitter.y), rd, 0.36, 0.34, tb, nb)) {
                        if (tb > 0.1 && tb < bestT) { bestT = tb; hitType = 4; hitN = nb; }
                    }
                }

                // Optical elements
                for (int i = 0; i < 8; i++) {
                    if (i >= uElemCount) break;
                    vec4 el = uElements[i];
                    int kind = int(el.w + 0.5);
                    vec3 roL = ro - vec3(el.x, 0.40, el.y);
                    roL.xz = rot2(-el.z) * roL.xz;
                    vec3 rdL = rd;
                    rdL.xz = rot2(-el.z) * rdL.xz;

                    float tb; float tfar; vec3 nb; vec3 nfar;
                    bool hit = (kind == 2)
                        ? hitFacetedDiamond(roL, rdL, tb, tfar, nb, nfar)
                        : hitBoxLocal(roL, rdL, vec3(0.74, 0.38, 0.055), tb, nb);
                    if (hit && tb > 0.1 && tb < bestT) {
                        bestT = tb;
                        hitType = 2;
                        hitIdx = i;
                        hitElem = el;
                        hitRoL = roL;
                        hitRdL = rdL;
                        hitNLoc = nb;
                        hitN = nb;
                        hitN.xz = rot2(el.z) * hitN.xz;
                    }
                }

                // Target receptors
                for (int i = 0; i < 6; i++) {
                    if (i >= uTargetCount) break;
                    vec4 tg = uTargets[i];
                    vec3 roL = ro - vec3(tg.x, 0.30, tg.y);
                    float tb; vec3 nb;
                    if (hitCylinderY(roL, rd, tg.z * 0.86, 0.30, tb, nb)) {
                        if (tb > 0.1 && tb < bestT) {
                            bestT = tb;
                            hitType = 3;
                            hitIdx = i;
                            hitTarg = tg;
                            hitTargCol = uTargetColors[i];
                            hitN = nb;
                        }
                    }
                }

                vec3 col = sampleBenchCeiling(rd);
                vec3 pHit = ro + rd * bestT;
                vec3 V = -rd;
                vec3 keyL = normalize(vec3(0.35, 0.88, 0.32));

                if (hitType == 1) {
                    col = shadeBenchFloor(pHit.xz, V, true);
                } else if (hitType == 2 && hitIdx >= 0) {
                    int kind = int(hitElem.w + 0.5);
                    if (kind == 0) {
                        // FIRST-SURFACE OPTICAL MIRROR: reflects the ACTUAL floor, tiles, and beams!
                        vec3 pLoc = hitRoL + hitRdL * bestT;
                        bool isFrame = abs(pLoc.y) > 0.33 || abs(pLoc.x) > 0.69;
                        if (isFrame) {
                            // Dark brushed anodized aluminum frame
                            vec3 H = normalize(keyL + V);
                            float spec = pow(max(0.0, dot(hitN, H)), 64.0) * 1.4;
                            col = vec3(0.07, 0.08, 0.095) * (0.5 + 0.8 * max(0.0, dot(hitN, keyL))) + vec3(0.7, 0.75, 0.82) * spec;
                        } else {
                            // Silvered optical mirror reflecting the actual bench scene
                            vec3 R = reflect(rd, hitN);
                            col = sampleBenchEnv(pHit + R * 0.02, R) * vec3(0.92, 0.95, 0.98);
                            vec3 H = normalize(keyL + V);
                            col += vec3(1.0) * pow(max(0.0, dot(hitN, H)), 240.0) * 1.8;
                        }
                    } else if (kind == 1) {
                        // DICHROIC 50/50 BEAM SPLITTER: reflects AND transmits the actual floor/beams!
                        float F = fresnelSchlick(max(0.0, dot(hitN, V)), 1.54);
                        vec3 refl = sampleBenchEnv(pHit + hitN * 0.02, reflect(rd, hitN));
                        vec3 trans = sampleBenchEnv(pHit + rd * 0.14, rd);
                        col = mix(trans * vec3(0.72, 0.92, 1.0), refl * vec3(0.85, 0.96, 1.0), clamp(F + 0.28, 0.0, 1.0));
                        vec3 H = normalize(keyL + V);
                        col += vec3(0.7, 0.92, 1.0) * pow(max(0.0, dot(hitN, H)), 280.0) * 2.6;
                    } else {
                        // REAL MULTI-BOUNCE RAY-TRACED DISPERSIVE DIAMOND (NO FAKE PASTEL!)
                        float F = fresnelSchlick(max(0.0, dot(hitN, V)), 2.417);
                        vec3 refl = sampleBenchEnv(pHit + hitN * 0.02, reflect(rd, hitN));
                        vec3 pLoc = hitRoL + hitRdL * bestT;
                        vec3 refrAccum = vec3(0.0);
                        for (int w = 0; w < 7; w++) {
                            float iorW = 2.417 + spectralOffset(w) * 0.095;
                            vec3 dirIn = refract(hitRdL, hitNLoc, 1.0 / iorW);
                            if (length(dirIn) < 0.001) dirIn = reflect(hitRdL, hitNLoc);
                            vec3 curO = pLoc + dirIn * 0.002;
                            vec3 curD = normalize(dirIn);
                            vec3 exitDirW = rd;
                            vec3 exitPosW = pHit;
                            for (int b = 0; b < 5; b++) {
                                float bt0, bt1; vec3 bn0, bn1;
                                if (!hitFacetedDiamond(curO, curD, bt0, bt1, bn0, bn1)) break;
                                vec3 bp = curO + curD * max(0.002, bt1);
                                vec3 outD = refract(curD, -bn1, iorW);
                                if (length(outD) < 0.001) {
                                    curD = reflect(curD, -bn1);
                                    curO = bp + curD * 0.002;
                                } else {
                                    exitDirW = outD;
                                    exitDirW.xz = rot2(hitElem.z) * exitDirW.xz;
                                    exitPosW = bp;
                                    exitPosW.xz = rot2(hitElem.z) * exitPosW.xz;
                                    exitPosW += vec3(hitElem.x, 0.40, hitElem.y);
                                    break;
                                }
                            }
                            refrAccum += spectralWeight(w) * sampleBenchEnv(exitPosW, exitDirW) * 1.45;
                        }
                        vec3 H = normalize(keyL + V);
                        float glint = pow(max(0.0, dot(hitN, H)), 380.0) * 6.5;
                        col = mix(refrAccum, refl, clamp(F * 1.1, 0.0, 1.0)) + vec3(1.0) * glint;
                    }
                } else if (hitType == 3 && hitIdx >= 0) {
                    // MACHINED DARK TITANIUM SOCKET + RECESSED GLOWING GLASS TARGET LENS
                    vec2 localXZ = pHit.xz - hitTarg.xy;
                    float rLocal = length(localXZ);
                    bool isLens = hitN.y > 0.5 && rLocal < hitTarg.z * 0.62;
                    vec3 H = normalize(keyL + V);
                    if (isLens) {
                        float F = fresnelSchlick(max(0.0, dot(hitN, V)), 1.65);
                        vec3 refl = sampleBenchCeiling(reflect(rd, hitN));
                        float glow = mix(0.32, 3.8, hitTarg.w);
                        col = hitTargCol * glow * (1.0 - 0.35 * (rLocal / (hitTarg.z * 0.62))) + refl * F * 0.85;
                    } else {
                        // Dark brushed titanium housing with specular rim
                        float ndl = max(0.0, dot(hitN, keyL));
                        float spec = pow(max(0.0, dot(hitN, H)), 80.0) * 1.6;
                        float band = smoothstep(0.04, 0.01, abs(pHit.y - 0.32));
                        col = vec3(0.055, 0.062, 0.075) * (0.4 + 0.9 * ndl + uRoomLum) +
                              vec3(0.65, 0.70, 0.78) * spec +
                              hitTargCol * band * mix(0.6, 3.2, hitTarg.w);
                    }
                } else if (hitType == 4) {
                    // MACHINED ANODIZED LASER EMITTER HOUSING
                    vec3 H = normalize(keyL + V);
                    float ndl = max(0.0, dot(hitN, keyL));
                    float spec = pow(max(0.0, dot(hitN, H)), 90.0) * 1.8;
                    float brassRing = smoothstep(0.05, 0.015, abs(pHit.y - 0.36));
                    vec3 metalCol = mix(vec3(0.06, 0.068, 0.082), vec3(0.45, 0.36, 0.22), brassRing);
                    col = metalCol * (0.45 + 0.85 * ndl + uRoomLum) + vec3(0.85, 0.88, 0.94) * spec;
                }

                // TIGHTLY COLLIMATED VOLUMETRIC OPTICAL LASER BEAMS + HIT-POINT GLINTS
                if (rd.y < -1e-4) {
                    float tBeamPlane = (0.36 - ro.y) / rd.y;
                    if (tBeamPlane > 0.1 && tBeamPlane < bestT + 0.35) {
                        vec2 bp = (ro + rd * tBeamPlane).xz;
                        for (int i = 0; i < 24; i++) {
                            if (i >= uBeamCount) break;
                            vec4 seg = uBeams[i];
                            vec4 bCol = uBeamColors[i];
                            float d = distToSegment2D(bp, seg.xy, seg.zw);
                            // Subtle drifting dust motes illuminated inside the laser mist
                            float dust = 0.72 + 0.56 * fbm(bp * 4.2 + vec2(uTime * 0.22, -uTime * 0.14));
                            float core = exp(-d * d * 2400.0) * 5.8;
                            float innerHalo = exp(-d * d * 180.0) * 1.35 * dust;
                            float outerMist = exp(-d * 10.5) * 0.22 * dust;
                            col += (vec3(1.0) * core + bCol.rgb * (innerHalo + outerMist)) * bCol.a;
                            // Bright specular flare dot where beam strikes an optical surface
                            float endFlare = exp(-dot(bp - seg.zw, bp - seg.zw) * 95.0) * 1.8;
                            col += mix(vec3(1.0), bCol.rgb, 0.45) * endFlare * bCol.a;
                        }
                    }
                }

                gl_FragColor = encodeHDR(col);
            }
        """

        /**
         * MODE 3: ACOUSTIC CRYSTAL TOY
         */
        private const val ACOUSTIC_CRYSTAL_FRAG = """
            uniform vec3 uLightDir;
            uniform vec4 uShards[14];
            uniform vec4 uShardMeta[14];

            bool hitShardLocal(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);
                for (int i = 0; i < 10; i++) {
                    vec3 pn; float pd;
                    if (i < 6) {
                        float a = float(i) * (PI / 3.0);
                        pn = vec3(cos(a), 0.0, sin(a));
                        pd = 0.22;
                    } else if (i == 6) { pn = normalize(vec3(0.45, 0.89, 0.0)); pd = 0.44; }
                    else if (i == 7) { pn = normalize(vec3(-0.45, 0.89, 0.0)); pd = 0.44; }
                    else if (i == 8) { pn = normalize(vec3(0.0, -0.89, 0.45)); pd = 0.44; }
                    else { pn = normalize(vec3(0.0, -0.89, -0.45)); pd = 0.44; }
                    float denom = dot(rd, pn);
                    float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            void main() {
                vec3 camR, camU, camF;
                vec3 rd = getCameraRay(camR, camU, camF);
                vec3 ro = uCamPos;
                vec3 L = normalize(uLightDir);

                float bestT = 1e5;
                int hitIdx = -1;
                vec4 hitShard = vec4(0.0);
                vec4 hitMeta = vec4(0.0);
                vec3 hitN = vec3(0.0, 1.0, 0.0);
                vec3 hitRoL = vec3(0.0);
                vec3 hitRdL = vec3(0.0);
                vec3 hitNLoc = vec3(0.0);

                for (int i = 0; i < 14; i++) {
                    vec4 sh = uShards[i];
                    vec3 oc = ro - sh.xyz;
                    float b = dot(oc, rd);
                    if (b * b - (dot(oc, oc) - 0.62 * 0.62) < 0.0) continue;

                    vec3 roL = oc; roL.xz = rot2(-sh.w) * roL.xz;
                    vec3 rdL = rd; rdL.xz = rot2(-sh.w) * rdL.xz;
                    float t0, t1; vec3 n0, n1;
                    if (hitShardLocal(roL, rdL, t0, t1, n0, n1) && t0 > 0.05 && t0 < bestT) {
                        bestT = t0;
                        hitIdx = i;
                        hitShard = sh;
                        hitMeta = uShardMeta[i];
                        hitRoL = roL;
                        hitRdL = rdL;
                        hitNLoc = n0;
                        hitN = n0;
                        hitN.xz = rot2(sh.w) * hitN.xz;
                    }
                }

                vec3 col = sampleHDR(rd, 0, L, 0.72);

                if (hitIdx >= 0) {
                    vec4 sh = hitShard;
                    vec4 meta = hitMeta;
                    float flash = meta.x;
                    vec3 tint = meta.yzw;
                    vec3 V = -rd;
                    float F = fresnelSchlick(max(0.0, dot(hitN, V)), 2.25);
                    vec3 refl = sampleHDR(reflect(rd, hitN), 0, L, 0.015);

                    vec3 pLoc = hitRoL + hitRdL * bestT;
                    vec3 refrAccum = vec3(0.0);
                    for (int w = 0; w < 7; w++) {
                        float iorW = 2.12 + spectralOffset(w) * 0.085;
                        vec3 dIn = refract(hitRdL, hitNLoc, 1.0 / iorW);
                        if (length(dIn) < 0.001) dIn = reflect(hitRdL, hitNLoc);
                        float bt0, bt1; vec3 bn0, bn1;
                        vec3 outW = rd;
                        if (hitShardLocal(pLoc + dIn * 0.002, dIn, bt0, bt1, bn0, bn1)) {
                            vec3 outD = refract(dIn, -bn1, iorW);
                            if (length(outD) < 0.001) outD = reflect(dIn, -bn1);
                            outW = outD;
                            outW.xz = rot2(sh.w) * outW.xz;
                        }
                        refrAccum += spectralWeight(w) * sampleHDR(outW, 0, L, 0.025);
                    }

                    vec3 H = normalize(L + V);
                    float spec = pow(max(0.0, dot(hitN, H)), 260.0) * 5.2;
                    col = mix(refrAccum * mix(vec3(1.0), tint * 1.25, 0.25 + flash * 0.5), refl, clamp(F * 1.15, 0.0, 1.0));
                    col += vec3(1.0, 0.98, 0.92) * spec + tint * flash * 2.4;
                }

                for (int i = 0; i < 14; i++) {
                    vec4 meta = uShardMeta[i];
                    if (meta.x < 0.02) continue;
                    vec3 toShard = normalize(uShards[i].xyz - ro);
                    vec3 diff = rd - toShard * dot(rd, toShard);
                    float angDist = length(diff);
                    if (angDist < 0.25) {
                        float x = dot(diff, camR);
                        float y = dot(diff, camU);
                        float a = atan(y, x);
                        float rays = pow(abs(cos(a * 3.0)), 14.0);
                        float glow = exp(-angDist * 34.0) * 1.4 + exp(-angDist * 14.0) * rays * 2.0;
                        col += mix(vec3(1.0), meta.yzw, 0.55) * glow * meta.x * 1.8;
                    }
                }

                gl_FragColor = encodeHDR(col);
            }
        """

        /**
         * MODE 4: HYPER-TACTILE MACRO INSPECTOR (2x2 SSAA!)
         *  0 = 33-plane Round Brilliant Diamond (7 bounces + 7-band Cauchy dispersion + crisp glints)
         *  1 = True Lipschitz-1 Smooth-Min Liquid Mercury Puddle + 3 Satellite Beads + Capillary Ripples
         *  2 = 26-facet Cut Glass Marble with Refracted Internal Dichroic Glass Swirl & Micro Bubbles
         */
        private const val MACRO_INSPECTOR_FRAG = """
            uniform vec3 uLightDir;
            uniform int uSpecimen;
            uniform int uEnvPreset;

            // Polynomial smooth-minimum (true Lipschitz-1 SDF blending!)
            float smin(float a, float b, float k) {
                float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
                return mix(b, a, h) - k * h * (1.0 - h);
            }

            // Flattened high-surface-tension mercury droplet (Lipschitz-1!)
            float sdMercuryDrop(vec3 p, vec3 c, float r, float squashY) {
                vec3 q = p - c;
                q.y *= squashY;
                return (length(q) - r) / squashY;
            }

            // Organic Liquid Mercury Puddle (5 coalescing lobes + 3 satellite mercury beads + capillary ripples)
            float mercurySDF(vec3 p) {
                // Main coalescing mercury puddle resting on y = -0.34
                float d = sdMercuryDrop(p, vec3(0.00, -0.14,  0.00), 0.72, 2.15);
                d = smin(d, sdMercuryDrop(p, vec3( 0.52, -0.17,  0.22), 0.52, 2.25), 0.24);
                d = smin(d, sdMercuryDrop(p, vec3(-0.48, -0.16,  0.30), 0.50, 2.20), 0.24);
                d = smin(d, sdMercuryDrop(p, vec3(-0.22, -0.18, -0.46), 0.46, 2.30), 0.22);
                d = smin(d, sdMercuryDrop(p, vec3( 0.34, -0.19, -0.38), 0.42, 2.35), 0.22);

                // Subtle animated liquid capillary ripple across the puddle crown
                float rXZ = length(p.xz);
                float ripple = 0.0045 * sin(rXZ * 18.0 - uTime * 2.4) * exp(-rXZ * 1.4);
                d -= ripple;

                // Three tiny detached satellite mercury beads nearby
                float b1 = sdMercuryDrop(p, vec3( 1.08, -0.27, -0.32), 0.14, 1.55);
                float b2 = sdMercuryDrop(p, vec3(-0.96, -0.29, -0.42), 0.10, 1.45);
                float b3 = sdMercuryDrop(p, vec3( 0.18, -0.28,  0.96), 0.12, 1.50);
                d = min(d, min(b1, min(b2, b3)));

                // Flatten contact base cleanly at y = -0.34 with slight inward meniscus curl
                return max(d, -0.34 - p.y);
            }

            vec3 mercuryNormal(vec3 p) {
                vec2 e = vec2(0.0012, 0.0);
                return normalize(vec3(
                    mercurySDF(p + e.xyy) - mercurySDF(p - e.xyy),
                    mercurySDF(p + e.yxy) - mercurySDF(p - e.yxy),
                    mercurySDF(p + e.yyx) - mercurySDF(p - e.yyx)
                ));
            }

            bool intersectBrilliantDiamond(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);

                // Table plane
                {
                    vec3 pn = vec3(0.0, 1.0, 0.0);
                    float pd = 0.34;
                    float denom = dot(rd, pn);
                    float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                    else {
                        float t = dist / denom;
                        if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } }
                        else { if (t < t1) { t1 = t; n1 = pn; } }
                    }
                }

                for (int i = 0; i < 8; i++) {
                    float a = float(i) * (PI / 4.0);
                    float aHalf = (float(i) + 0.5) * (PI / 4.0);
                    {
                        vec3 pn = normalize(vec3(cos(aHalf) * 0.342, 0.940, sin(aHalf) * 0.342));
                        float pd = 0.45;
                        float denom = dot(rd, pn); float dist = pd - dot(ro, pn);
                        if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                        else { float t = dist / denom; if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } } else { if (t < t1) { t1 = t; n1 = pn; } } }
                    }
                    {
                        vec3 pn = normalize(vec3(cos(a) * 0.566, 0.824, sin(a) * 0.566));
                        float pd = 0.58;
                        float denom = dot(rd, pn); float dist = pd - dot(ro, pn);
                        if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                        else { float t = dist / denom; if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } } else { if (t < t1) { t1 = t; n1 = pn; } } }
                    }
                    {
                        vec3 pn = vec3(cos(a), 0.0, sin(a));
                        float pd = 0.94;
                        float denom = dot(rd, pn); float dist = pd - dot(ro, pn);
                        if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                        else { float t = dist / denom; if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } } else { if (t < t1) { t1 = t; n1 = pn; } } }
                    }
                    {
                        vec3 pn = normalize(vec3(cos(aHalf) * 0.653, -0.757, sin(aHalf) * 0.653));
                        float pd = 0.63;
                        float denom = dot(rd, pn); float dist = pd - dot(ro, pn);
                        if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                        else { float t = dist / denom; if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } } else { if (t < t1) { t1 = t; n1 = pn; } } }
                    }
                }
                return t0 < t1 && t1 > 0.0;
            }

            bool intersectCutMarble(vec3 ro, vec3 rd, out float t0, out float t1, out vec3 n0, out vec3 n1) {
                t0 = -1e5; t1 = 1e5;
                n0 = vec3(0.0, 1.0, 0.0); n1 = vec3(0.0, -1.0, 0.0);
                float b = dot(ro, rd);
                float disc = b * b - (dot(ro, ro) - 1.02 * 1.02);
                if (disc < 0.0) return false;
                float s = sqrt(disc);
                t0 = -b - s; t1 = -b + s;
                n0 = normalize(ro + rd * t0);
                n1 = normalize(ro + rd * t1);

                for (int i = 0; i < 18; i++) {
                    vec3 pn;
                    if (i < 6) {
                        float a = float(i) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.866, 0.5, sin(a) * 0.866));
                    } else if (i < 12) {
                        float a = (float(i - 6) + 0.5) * (PI / 3.0);
                        pn = normalize(vec3(cos(a) * 0.866, -0.5, sin(a) * 0.866));
                    } else {
                        float a = float(i - 12) * (PI / 3.0);
                        pn = vec3(cos(a), 0.0, sin(a));
                    }
                    float pd = 0.955;
                    float denom = dot(rd, pn); float dist = pd - dot(ro, pn);
                    if (abs(denom) < 1e-6) { if (dist < 0.0) return false; }
                    else { float t = dist / denom; if (denom < 0.0) { if (t > t0) { t0 = t; n0 = pn; } } else { if (t < t1) { t1 = t; n1 = pn; } } }
                }
                return t0 < t1 && t1 > 0.0;
            }

            vec3 sampleMarbleCore(vec3 ro, vec3 rd, float maxT) {
                vec3 accum = vec3(0.0);
                float stepLen = maxT / 20.0;
                for (int s = 1; s < 20; s++) {
                    vec3 p = ro + rd * (float(s) * stepLen);
                    float r = length(p);
                    if (r > 0.78) continue;
                    float twist = p.y * 4.6 + uTime * 0.35;
                    vec2 q = rot2(twist) * p.xz;
                    float ribbon1 = exp(-pow(abs(q.x), 2.0) * 75.0) * exp(-pow(abs(q.y) - 0.16, 2.0) * 20.0);
                    float ribbon2 = exp(-pow(abs(q.y), 2.0) * 75.0) * exp(-pow(abs(q.x) - 0.18, 2.0) * 20.0);
                    // Suspended tiny specular air bubbles inside the glass
                    float bub = exp(-pow(length(p - vec3(0.24, 0.18, -0.16)), 2.0) * 900.0) +
                                exp(-pow(length(p - vec3(-0.22, -0.14, 0.20)), 2.0) * 1100.0);
                    float fade = smoothstep(0.76, 0.24, r);
                    accum += vec3(0.05, 0.62, 1.35) * ribbon1 * fade * 0.28;
                    accum += vec3(1.25, 0.36, 0.14) * ribbon2 * fade * 0.24;
                    accum += vec3(1.8, 1.9, 2.0) * bub * 0.65;
                }
                return accum;
            }

            vec3 traceMacroRay(vec3 ro, vec3 rd, vec3 L) {
                vec3 col = sampleHDR(rd, uEnvPreset, L, 0.62);

                if (uSpecimen == 0) {
                    float t0, t1; vec3 n0, n1;
                    if (intersectBrilliantDiamond(ro, rd, t0, t1, n0, n1) && t0 > 0.05) {
                        vec3 pHit = ro + rd * t0;
                        vec3 V = -rd;
                        float F = fresnelSchlick(max(0.0, dot(n0, V)), 2.417);
                        vec3 envRefl = sampleHDR(reflect(rd, n0), uEnvPreset, L, 0.008);

                        vec3 refrAccum = vec3(0.0);
                        for (int w = 0; w < 7; w++) {
                            float iorW = 2.417 + spectralOffset(w) * 0.105;
                            vec3 dirIn = refract(rd, n0, 1.0 / iorW);
                            if (length(dirIn) < 0.001) dirIn = reflect(rd, n0);
                            vec3 curO = pHit + dirIn * 0.0015;
                            vec3 curD = normalize(dirIn);
                            float pathLen = 0.0;
                            vec3 exitDir = rd;

                            for (int b = 0; b < 7; b++) {
                                float bt0, bt1; vec3 bn0, bn1;
                                if (!intersectBrilliantDiamond(curO, curD, bt0, bt1, bn0, bn1)) break;
                                float stepT = max(0.0015, bt1);
                                pathLen += stepT;
                                vec3 bp = curO + curD * stepT;
                                vec3 outD = refract(curD, -bn1, iorW);
                                if (length(outD) < 0.001) {
                                    curD = reflect(curD, -bn1);
                                    curO = bp + curD * 0.0015;
                                } else {
                                    exitDir = outD;
                                    break;
                                }
                            }
                            vec3 envOut = sampleHDR(exitDir, uEnvPreset, L, 0.008);
                            refrAccum += spectralWeight(w) * envOut * exp(-vec3(0.012, 0.010, 0.008) * pathLen);
                        }

                        vec3 H = normalize(L + V);
                        float glint = pow(max(0.0, dot(n0, H)), 460.0) * 8.5;
                        return mix(refrAccum * 1.22, envRefl, clamp(F * 1.08, 0.0, 1.0)) + vec3(1.0, 0.98, 0.94) * glint;
                    }
                    // Grounded studio plinth beneath the diamond with subtle spectral fire caustics
                    float tPlinth = (rd.y < -1e-4) ? ((-0.92 - ro.y) / rd.y) : 1e5;
                    if (tPlinth < 16.0) {
                        vec3 hp = ro + rd * tPlinth;
                        float r = length(hp.xz);
                        float micro = fbm(hp.xz * 4.2);
                        vec3 plinthBase = (uEnvPreset == 1)
                            ? mix(vec3(0.025, 0.03, 0.048), vec3(0.05, 0.058, 0.085), micro)
                            : ((uEnvPreset == 2)
                                ? mix(vec3(0.88, 0.90, 0.93), vec3(0.95, 0.96, 0.98), micro)
                                : mix(vec3(0.70, 0.65, 0.58), vec3(0.82, 0.77, 0.70), micro));
                        float sh = mix(0.32, 1.0, smoothstep(0.18, 1.15, r));
                        float fAng = atan(hp.z, hp.x);
                        float fPetals = pow(0.5 + 0.5 * cos(fAng * 8.0), 8.0) * exp(-pow(r - 0.95, 2.0) * 7.5);
                        vec3 fire = (0.5 + 0.5 * cos(fAng * 3.0 + vec3(0.0, 2.1, 4.2))) * fPetals * 1.6;
                        vec3 reflEnv = sampleHDR(reflect(rd, vec3(0.0, 1.0, 0.0)), uEnvPreset, L, 0.30);
                        float pf = fresnelSchlick(max(0.0, -rd.y), 1.48);
                        vec3 pCol = mix(plinthBase * sh, reflEnv * sh, pf * 0.34) + fire;
                        return mix(col, pCol, smoothstep(5.4, 1.8, r));
                    }
                    return col;
                }

                if (uSpecimen == 1) {
                    // LIQUID MERCURY PUDDLE + SATELLITE BEADS
                    float tPlinth = (rd.y < -1e-4) ? ((-0.34 - ro.y) / rd.y) : 1e5;

                    // Intersect bounding sphere R=1.65 first so raymarch starts right at the puddle & NEVER overshoots!
                    float bSph = dot(ro, rd);
                    float cSph = dot(ro, ro) - 1.65 * 1.65;
                    float discSph = bSph * bSph - cSph;
                    bool hitMerc = false;
                    float t = 1e5;

                    if (discSph > 0.0) {
                        float sSph = sqrt(discSph);
                        float tStart = max(0.05, -bSph - sSph);
                        float tEnd = min(tPlinth, -bSph + sSph);
                        t = tStart;
                        for (int s = 0; s < 64; s++) {
                            if (t > tEnd) break;
                            float d = mercurySDF(ro + rd * t);
                            if (d < 0.0008) { hitMerc = true; break; }
                            t += max(0.004, d * 0.85);
                        }
                    }

                    if (hitMerc && t < tPlinth) {
                        vec3 p = ro + rd * t;
                        vec3 N = mercuryNormal(p);
                        vec3 V = -rd;
                        vec3 R = reflect(rd, N);
                        float ndv = max(0.0, dot(N, V));
                        // Authentic liquid mercury conductor Fresnel (cool silver-chrome mirror)
                        vec3 F = mix(vec3(0.86, 0.89, 0.94), vec3(1.0), pow(1.0 - ndv, 4.0));
                        vec3 envRefl = sampleHDR(R, uEnvPreset, L, 0.008);
                        vec3 H = normalize(L + V);
                        float spec = pow(max(0.0, dot(N, H)), 420.0) * 6.5;
                        // Realistic dark reflection meniscus right where mercury meets the surface
                        float meniscusAO = smoothstep(-0.35, -0.22, p.y);
                        return envRefl * F * (0.38 + 0.62 * meniscusAO) + vec3(1.0, 0.99, 0.97) * spec;
                    } else if (tPlinth < 18.0) {
                        vec3 hp = ro + rd * tPlinth;
                        float r = length(hp.xz);
                        float micro = fbm(hp.xz * 4.0);
                        vec3 plinthBase = (uEnvPreset == 1)
                            ? mix(vec3(0.03, 0.035, 0.052), vec3(0.055, 0.062, 0.088), micro)
                            : ((uEnvPreset == 2)
                                ? mix(vec3(0.88, 0.90, 0.93), vec3(0.95, 0.96, 0.98), micro)
                                : mix(vec3(0.72, 0.67, 0.60), vec3(0.82, 0.78, 0.72), micro));
                        // Soft contact shadow directly from mercurySDF distance!
                        float sdFloor = mercurySDF(vec3(hp.x, -0.26, hp.z));
                        float contactAO = smoothstep(-0.02, 0.34, sdFloor);
                        // Directional shadow from key light
                        float shSd = mercurySDF(vec3(hp.x + L.x * 0.25, -0.18, hp.z + L.z * 0.25));
                        float dirSh = smoothstep(-0.05, 0.32, shSd);
                        float sh = mix(0.26, 1.0, contactAO * (0.45 + 0.55 * dirSh));

                        vec3 reflEnv = sampleHDR(reflect(rd, vec3(0.0, 1.0, 0.0)), uEnvPreset, L, 0.28);
                        float pf = fresnelSchlick(max(0.0, -rd.y), 1.48);
                        vec3 plinthCol = mix(plinthBase * sh, reflEnv * sh, pf * 0.38);
                        return mix(col, plinthCol, smoothstep(5.4, 1.8, r));
                    }
                    return col;
                }

                // SPECIMEN 2: CUT GLASS MARBLE
                float t0, t1; vec3 n0, n1;
                if (intersectCutMarble(ro, rd, t0, t1, n0, n1) && t0 > 0.05) {
                    vec3 pHit = ro + rd * t0;
                    vec3 V = -rd;
                    float F = fresnelSchlick(max(0.0, dot(n0, V)), 1.58);
                    vec3 envRefl = sampleHDR(reflect(rd, n0), uEnvPreset, L, 0.01);

                    vec3 refrAccum = vec3(0.0);
                    for (int w = 0; w < 7; w++) {
                        float iorW = 1.58 + spectralOffset(w) * 0.055;
                        vec3 dirIn = refract(rd, n0, 1.0 / iorW);
                        if (length(dirIn) < 0.001) dirIn = reflect(rd, n0);
                        vec3 curO = pHit + dirIn * 0.002;
                        vec3 curD = normalize(dirIn);

                        float bt0, bt1; vec3 bn0, bn1;
                        vec3 exitDir = curD;
                        float innerLen = 1.6;
                        if (intersectCutMarble(curO, curD, bt0, bt1, bn0, bn1)) {
                            innerLen = max(0.05, bt1);
                            vec3 outD = refract(curD, -bn1, iorW);
                            exitDir = (length(outD) < 0.001) ? reflect(curD, -bn1) : outD;
                        }
                        vec3 coreGlow = sampleMarbleCore(curO, curD, innerLen);
                        vec3 envOut = sampleHDR(exitDir, uEnvPreset, L, 0.015);
                        refrAccum += spectralWeight(w) * (envOut * 0.88 + coreGlow * 1.55);
                    }

                    vec3 H = normalize(L + V);
                    float glint = pow(max(0.0, dot(n0, H)), 340.0) * 6.5;
                    return mix(refrAccum, envRefl, clamp(F * 1.12, 0.0, 1.0)) + vec3(1.0, 0.98, 0.94) * glint;
                }
                // Grounded studio plinth beneath the cut glass marble with refracted dichroic caustic pool
                float tPlinthM = (rd.y < -1e-4) ? ((-1.02 - ro.y) / rd.y) : 1e5;
                if (tPlinthM < 16.0) {
                    vec3 hp = ro + rd * tPlinthM;
                    float r = length(hp.xz);
                    float micro = fbm(hp.xz * 4.2);
                    vec3 plinthBase = (uEnvPreset == 1)
                        ? mix(vec3(0.025, 0.03, 0.048), vec3(0.05, 0.058, 0.085), micro)
                        : ((uEnvPreset == 2)
                            ? mix(vec3(0.88, 0.90, 0.93), vec3(0.95, 0.96, 0.98), micro)
                            : mix(vec3(0.70, 0.65, 0.58), vec3(0.82, 0.77, 0.70), micro));
                    float sh = mix(0.32, 1.0, smoothstep(0.20, 1.18, r));
                    vec2 focus = -L.xz / max(0.25, L.y) * 0.75;
                    float cf = length(hp.xz - focus);
                    vec3 caustic = vec3(0.18, 0.75, 1.25) * exp(-cf * cf * 6.5) * 1.4 +
                                   vec3(1.15, 0.55, 0.25) * exp(-pow(abs(cf - 0.35), 2.0) * 28.0) * 0.9;
                    vec3 reflEnv = sampleHDR(reflect(rd, vec3(0.0, 1.0, 0.0)), uEnvPreset, L, 0.30);
                    float pf = fresnelSchlick(max(0.0, -rd.y), 1.48);
                    vec3 pCol = mix(plinthBase * sh, reflEnv * sh, pf * 0.32) + caustic;
                    return mix(col, pCol, smoothstep(5.4, 1.8, r));
                }
                return col;
            }

            void main() {
                vec3 camR, camU, camF;
                vec3 L = normalize(uLightDir);
                vec3 rdCenter = getCameraRay(camR, camU, camF);

                // 2x2 SSAA inside hero object bounding sphere for razor-sharp photographic edges!
                float b = dot(uCamPos, rdCenter);
                bool nearHero = (b * b - (dot(uCamPos, uCamPos) - 1.72 * 1.72)) > 0.0;
                vec3 col;
                if (nearHero) {
                    col = 0.25 * (
                        traceMacroRay(uCamPos, getCameraRayOffset(vec2(-0.25, -0.25), camR, camU, camF), L) +
                        traceMacroRay(uCamPos, getCameraRayOffset(vec2( 0.25, -0.25), camR, camU, camF), L) +
                        traceMacroRay(uCamPos, getCameraRayOffset(vec2(-0.25,  0.25), camR, camU, camF), L) +
                        traceMacroRay(uCamPos, getCameraRayOffset(vec2( 0.25,  0.25), camR, camU, camF), L)
                    );
                } else {
                    col = traceMacroRay(uCamPos, rdCenter, L);
                }

                gl_FragColor = encodeHDR(col);
            }
        """
    }
}
