# Stress3D (Android, Kotlin, OpenGL ES 3.0)

Instanced-rendering GPU/CPU stress test with procedural maps.

## Build
* Android Studio: open the folder, let Gradle sync, run on a real device.
* Command line: `./gradlew :app:assembleDebug` (APK in `app/build/outputs/apk/debug/`).
* GitHub Actions: `.github/workflows/build.yml` builds the debug APK and uploads it as an artifact
  (the repository root must be this folder).

## Use
Tap the gear button for the settings window. The top line shows FPS, resolution, drawn instances / triangles.

Maps: City, Island, Dungeon, Lake, Port, Mountains, Forest, Space, Desert, Inside PC.

Scene: count per type (100..400 000), object motion, frustum culling, LOD, triplanar procedural textures.
Light: shadows, 3 shadow cascades, sky, fog, planar water reflections, bloom.
GPU load: render resolution 50..200%, MSAA 2/4/8x (limited by the device), heavy fragment shader (3 levels),
particles (vertex-shader animated or compute-shader simulated, up to 1M; compute needs OpenGL ES 3.1).
CPU load: up to 50 000 physics spheres with collisions (CPU time is shown in the top line).
Visible share by type: per model type slider (applies live).
Custom model: load your own .obj or .glb (embedded binary glTF, no Draco); it replaces the monkey.
Results: "Save result" appends a CSV line (settings + avg/min/1% low FPS over the last ~1000 frames)
to `stress_results.csv` in the app's external files folder
(Android/data/com.example.stress/files/). "Show saved results" lists the latest runs, "Device info" shows GPU details.

Not included: a Vulkan backend (it would be a separate native C++ project).
