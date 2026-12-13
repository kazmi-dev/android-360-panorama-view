# panorama-compose

A 360° panorama viewer for Jetpack Compose. Shows full equirectangular panoramas, partial panoramas and ordinary photos. Built on OpenGL, so dragging and zooming stay smooth.

Need classic XML views instead? Use [`panorama-xml`](../panorama-xml/README.md). This module depends on it and adds only the Compose layer.

## Install

Add JitPack to `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}
```

Then add the dependency:

```kotlin
dependencies {
    implementation("com.github.kazmi-dev.android-360-panorama-view:panorama-compose:1.0.2")
}
```

`minSdk 29`. The module declares the `INTERNET` permission, which is needed only for loading URLs.

## Quick start

```kotlin
Panorama360(
    source = PanoramaSource.Url("https://example.com/pano.jpg"),
    modifier = Modifier.fillMaxSize(),
)
```

Drag to look around, fling, pinch to zoom, double-tap to toggle zoom.

## Image sources

| Source | Example |
|---|---|
| URL | `PanoramaSource.Url("https://…")` |
| Resource | `PanoramaSource.Resource(R.drawable.pano)` |
| Uri | `PanoramaSource.UriSource(uri)` |
| File | `PanoramaSource.FileSource(file)` |
| Bitmap | `PanoramaSource.Bitmap(bitmap)` or `Panorama360(bitmap = bitmap)` |

Images are decoded off the main thread and shrunk to `maxImageDimension`. Pass `null` to clear. Changing the source crossfades to the new image.

**Image shapes** (`PanoramaConfig.coverage`, default `Auto`):
- 2:1 → full 360° × 180° sphere.
- Wider than 2:1 → wraps 360° horizontally.
- Anything else (ordinary photo) → a flat patch; the camera stops at its edges.
- Override with `PanoramaCoverage.Degrees(horizontal, vertical)`.

## State and controls

```kotlin
val state = rememberPanoramaState()

Panorama360(source = source, state = state, modifier = Modifier.fillMaxSize())

Button(onClick = { state.isGyroEnabled = !state.isGyroEnabled }) { Text("Gyro") }
Button(onClick = { state.lookAt(yawDegrees = 90f, pitchDegrees = 10f) }) { Text("Look right") }
```

| Read | Meaning |
|---|---|
| `state.yawDegrees` / `pitchDegrees` | Where the camera points (yaw 0 = image centre, grows turning right) |
| `state.fieldOfViewDegrees` | Zoom; smaller is closer |
| `state.loadState` | `Idle`, `Loading`, `Loaded`, `Error(cause)` |
| `state.isMoving`, `state.hasUserMovedCamera` | Animation or fling running; user touched the camera |
| `state.isGyroSupported` | Device has a rotation sensor |

| Change | Meaning |
|---|---|
| `state.isGyroEnabled = true` | Steer by moving the phone (touch pauses it) |
| `state.isAutoRotateEnabled = true` | Spin slowly when idle; touch pauses it |
| `state.lookAt(yaw, pitch, fov?, animate, durationMs)` | Glide or jump to a direction |
| `state.setCamera(yaw, pitch, fov?)` | Jump instantly |
| `state.zoomTo(fov)` / `state.resetCamera()` | Zoom / back to start |
| `state.retry()` | Reload after an error |

`rememberPanoramaState(gyroEnabled, autoRotateEnabled)` sets the starting values. The camera, gyro and auto-rotate settings survive rotation and process death.

## Configuration

```kotlin
Panorama360(
    source = source,
    config = PanoramaConfig(maxFovDeg = 90f, invertDrag = true, backgroundColor = Color.Black.toArgb()),
)
```

| Option | Default | Meaning |
|---|---|---|
| `initialFovDeg` / `minFovDeg` / `maxFovDeg` | 100 / 35 / 120 | Starting, closest and widest zoom |
| `doubleTapFovDeg` | 60 | Zoom reached by double-tap |
| `maxPitchDeg` | 85 | How far up or down the user can look |
| `rotateEnabled`, `zoomEnabled`, `doubleTapZoomEnabled`, `flingEnabled` | true | Turn individual gestures off |
| `invertDrag` | false | Reverse drag direction |
| `flingFriction`, `maxFlingSpeed` | 3.5, 12 | Fling feel |
| `backgroundColor` | `0xFF121212` | Colour behind the image |
| `coverage` | `Auto` | See image shapes above |
| `autoRotateSpeedDegPerSec`, `autoRotateResumeDelayMs` | 6, 2500 | Auto-rotate behaviour |
| `crossfadeDurationMs` | 350 | Fade between images; 0 = instant |
| `maxImageDimension` | 4096 | Largest side of loaded images |

## Other parameters

| Parameter | Use |
|---|---|
| `resetCameraOnNewImage` | Point the camera back at the start when `source` changes (default true) |
| `contentDescription` | Text for screen readers; TalkBack can also turn, look and zoom |
| `onSingleTap(x, y)` | Tap that isn't a drag or pinch; return true if handled |
| `onImageDisplayed` | Image is on screen |
| `onError(Throwable)` | Loading, decoding or rendering failed |
| `loadingContent`, `errorContent` | Composables drawn on top while loading or after a failure |

## Notes
- Use `Modifier.fillMaxSize()` or give the viewer a size.
- Don't recycle a bitmap you passed in while it is shown.
- The gyro follows heading and tilt only; the horizon doesn't roll with the phone.

## License

MIT. See [LICENSE](../LICENSE).
