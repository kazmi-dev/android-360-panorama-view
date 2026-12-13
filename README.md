# Android 360° Panorama View

Interactive 360° panorama viewer for Android. Drag, fling, pinch and double-tap to explore. Loads from URL, resource, Uri, file or bitmap, and also shows ordinary photos.

**Features:** gyroscope mode · auto-rotate · full camera control · configurable zoom and gestures · crossfade between images · load, error and ready callbacks · state saved across rotation · TalkBack support

**Latest version: 1.0.2**

## Install

`minSdk 29`.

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

Then pick one module:

```kotlin
// Jetpack Compose
implementation("com.github.kazmi-dev.android-360-panorama-view:panorama-compose:1.0.2")

// XML / classic views
implementation("com.github.kazmi-dev.android-360-panorama-view:panorama-xml:1.0.2")
```

`panorama-compose` includes `panorama-xml`; the XML module has no Compose dependency.

## Compose

```kotlin
val state = rememberPanoramaState()

Panorama360(
    source = PanoramaSource.Url("https://example.com/pano.jpg"),
    state = state,
    config = PanoramaConfig(maxFovDeg = 90f),
    modifier = Modifier.fillMaxSize(),
)

state.isGyroEnabled = true          // steer by moving the phone
state.isAutoRotateEnabled = true    // spin while idle
state.lookAt(yawDegrees = 90f)      // glide to a direction
```

## XML

```xml
<com.kazmi.dev.android360.panorama.xml.PanoramaView
    android:id="@+id/panorama"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    app:panorama_src="@drawable/pano" />
```

```kotlin
binding.panorama.load(PanoramaSource.Url("https://example.com/pano.jpg"))
binding.panorama.isGyroEnabled = true
binding.panorama.lookAt(yawDeg = 90f)
```

## Image sources

`PanoramaSource.Url(...)` · `.Resource(id)` · `.UriSource(uri)` · `.FileSource(file)` · `.Bitmap(bitmap)`

A 2:1 image wraps the full sphere, a wider strip wraps 360°, and any other photo shows as a flat patch the camera can't leave.

## Common settings (`PanoramaConfig`)

| Option | Default | Meaning |
|---|---|---|
| `minFovDeg` / `maxFovDeg` | 35 / 120 | Closest and widest zoom |
| `rotateEnabled`, `zoomEnabled`, `doubleTapZoomEnabled`, `flingEnabled` | true | Turn gestures off |
| `invertDrag` | false | Reverse drag direction |
| `backgroundColor` | `0xFF121212` | Colour behind the image |
| `crossfadeDurationMs` | 350 | Fade between images |
| `maxImageDimension` | 4096 | Largest side of loaded images |

## Full docs

- [panorama-compose](panorama-compose/README.md): state, controls, every option and parameter
- [panorama-xml](panorama-xml/README.md): callbacks, controls, XML attributes

`:app` is a sample app module.

## License

MIT. Free for personal and commercial use. See [LICENSE](LICENSE).
