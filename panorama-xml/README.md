# panorama-xml

A 360° panorama viewer for classic Android views (XML or code). Shows full equirectangular panoramas, partial panoramas and ordinary photos. Built on OpenGL, so dragging and zooming stay smooth.

Using Jetpack Compose? Use [`panorama-compose`](../panorama-compose/README.md), which builds on this module.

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
    implementation("com.github.kazmi-dev.android-360-panorama-view:panorama-xml:1.0.2")
}
```

`minSdk 29`. The module declares the `INTERNET` permission, which is needed only for loading URLs. It has no Compose dependency.

## Quick start

```xml
<com.kazmi.dev.android360.panorama.xml.PanoramaView
    android:id="@+id/panorama"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    app:panorama_src="@drawable/pano" />
```

```kotlin
binding.panorama.load(PanoramaSource.Url("https://example.com/pano.jpg"))
```

Drag to look around, fling, pinch to zoom, double-tap to toggle zoom.

## Image sources

`view.load(source)` decodes off the main thread and crossfades from the previous image.

| Source | Example |
|---|---|
| URL | `PanoramaSource.Url("https://…")` |
| Resource | `PanoramaSource.Resource(R.drawable.pano)` |
| Uri | `PanoramaSource.UriSource(uri)` |
| File | `PanoramaSource.FileSource(file)` |
| Bitmap | `PanoramaSource.Bitmap(bitmap)` or `view.setPanorama(bitmap, resetCamera = true)` |

`view.clear()` removes the image. `view.reload()` retries after an error.

**Image shapes** (`config.coverage`, default `Auto`):
- 2:1 → full 360° × 180° sphere.
- Wider than 2:1 → wraps 360° horizontally.
- Anything else (ordinary photo) → a flat patch; the camera stops at its edges.
- Override with `PanoramaCoverage.Degrees(horizontal, vertical)`.

## Controls and state

| Member | Meaning |
|---|---|
| `isGyroEnabled` | Steer by moving the phone (touch pauses it); check `isGyroSupported` first |
| `isAutoRotateEnabled` | Spin slowly when idle; touch pauses it |
| `lookAt(yawDeg, pitchDeg, fovDeg?, animate, durationMs)` | Glide or jump to a direction |
| `setCamera(yawDeg, pitchDeg, fovDeg)` | Jump instantly |
| `zoomTo(fovDeg)` / `resetCamera()` | Zoom / back to start |
| `yawDegrees`, `pitchDegrees`, `fieldOfViewDegrees` | Current camera (yaw 0 = image centre, grows turning right) |
| `loadState` | `Idle`, `Loading`, `Loaded`, `Error(cause)` |
| `isMoving`, `hasUserMovedCamera` | Animation or fling running; user touched the camera |
| `release()` | Stop background work when you're done with the view |

The camera, gyro and auto-rotate settings are saved and restored with the view's id.

## Callbacks

```kotlin
view.onLoadStateChanged = { state -> /* Loading, Loaded, Error */ }
view.onImageDisplayed = { /* image is on screen */ }
view.onError = { throwable -> /* loading, decoding or rendering failed */ }
view.onCameraChanged = { camera -> /* yaw, pitch, verticalFov in radians */ }
view.onSingleTap = { x, y -> true /* return true if handled */ }
```

## Configuration

```kotlin
view.config = PanoramaConfig(maxFovDeg = 90f, invertDrag = true)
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

### XML attributes

`panorama_src`, `panorama_initialFov`, `panorama_minFov`, `panorama_maxFov`, `panorama_doubleTapFov`, `panorama_maxPitch`, `panorama_flingFriction`, `panorama_rotateEnabled`, `panorama_zoomEnabled`, `panorama_doubleTapZoomEnabled`, `panorama_flingEnabled`, `panorama_invertDrag`, `panorama_backgroundColor`, `panorama_autoRotate`, `panorama_autoRotateSpeed`, `panorama_autoRotateDelay`, `panorama_gyroEnabled`, `panorama_crossfadeDuration`, `panorama_coverageHorizontal`, `panorama_coverageVertical`.

## Notes
- Don't recycle a bitmap you passed in while it is shown.
- TalkBack can turn, look and zoom the view; set `contentDescription` for a label.
- The gyro follows heading and tilt only; the horizon doesn't roll with the phone.

## License

MIT. See [LICENSE](../LICENSE).
