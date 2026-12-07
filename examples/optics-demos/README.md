# Materia Interactive Optics Demos (`0.4.3.0`)

Five tactile optical, caustic, gem-cutting, puzzle, and acoustic demos powered by Materia's `io.materia.optics`, `MeshSlicer`, `ProceduralEnvironment`, `HarmonicChimeSynth`, and upgraded physical/optical WebGL renderer.

## Demos Included

1. **Sunlit Caustics Sandbox (`#caustics`)** — Bright sunlit studio table or shallow water surface; drop, move, rotate, and resize prisms, biconvex lenses, and faceted crystals while dragging the sun/spotlight to watch overlapping rainbow caustics dance in real time.
2. **Live Gem Cutter (`#gem-cutter`)** — Start with a rough, cloudy crystal and slice flat planes off it in real time; every cut updates the mesh via `MeshSlicer` and re-evaluates TIR trapping, brilliance, and spectral fire via `OpticalRayTracer`.
3. **Optical Puzzle (`#optical-puzzle`)** — Minimalist 3-level optical bench where a white beam splits through mirrors, 50/50 splitters, and dispersive diamonds into Red, Green, Blue, and White targets, illuminating the room as beams lock in.
4. **Acoustic Crystal Toy (`#acoustic-crystal`)** — Floating cluster of crystal shards where sweeping the cursor or tilting a phone shifts the light angle, triggering harmonic glass-harp chimes on every glint and rainbow flare.
5. **Hyper-Tactile Macro Inspector (`#macro-inspector`)** — Inspect a brilliant-cut diamond, liquid mercury puddle, or cut glass marble across swappable studio environments (Sunlit Window, Neon Street, White Photography Tent).

## Running

Browser showcase (all 5 demos with instant tab switching):
```bash
./gradlew :examples:optics-demos:runJs -x compileShaders
```

Headless JVM simulation summary:
```bash
./gradlew :examples:optics-demos:runJvm -x compileShaders
```
