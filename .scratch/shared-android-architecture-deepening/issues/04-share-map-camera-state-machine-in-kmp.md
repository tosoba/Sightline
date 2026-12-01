# 04: Share MapCameraStateMachine in KMP and fix Android single-Place zero-area bounds and initial-restore camera snap

**What to build:** Move `MapCameraStateMachine` (`MapCameraPurpose`, `MapCameraPhase`, `MapCameraCommand`) into shared Kotlin Multiplatform code in `:core:domain` (`commonMain`) so both Android (`MapScreen` and `PlaceCategoryScreen`) and iOS (`MapLibreMapView`) drive their map cameras from the same state machine. This fixes Android's single-Place and co-located zero-area `GeoBounds` bug (`west == east`, `south == north`) by centering at minimum zoom 15, prevents initial Place emissions from clobbering a restored map camera position, and fixes the bug where clearing all Place Categories on Android unexpectedly snaps the camera back to an old saved position.

**Blocked by:** 01: Deepen PlacesCoordinator onto a single state interface, retain pre-location Place Category selections, and deduplicate :shared test fakes

**Status:** resolved

- [x] A pure shared `MapCameraStateMachine` in `:core:domain` (`commonMain`) models `MapCameraPurpose` (`Main`, `Category`), `MapCameraPhase` (`AwaitingStyle`, `Ready`), and `MapCameraCommand` (`RestoreCamera`, `FitBounds`, `CenterOn`):

```kotlin
// Shared state machine types (from spec)
enum class MapCameraPurpose {
  Main,
  Category,
}

sealed interface MapCameraPhase {
  data object AwaitingStyle : MapCameraPhase

  data class Ready(
    val hasRestoredInitialCamera: Boolean,
    val lastFittedPlaces: List<Place>?,
  ) : MapCameraPhase
}

sealed interface MapCameraCommand {
  data class RestoreCamera(val position: MapCameraPosition) : MapCameraCommand

  data class FitBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
  ) : MapCameraCommand

  data class CenterOn(
    val location: GeoLocation,
    val minZoom: Double = 15.0,
    val animated: Boolean,
  ) : MapCameraCommand
}
```

- [x] When a single `Place` or multiple co-located `Place`s produce degenerate bounds (`north - south < 1e-5 && east - west < 1e-5`), `MapCameraStateMachine` emits `MapCameraCommand.CenterOn(firstPlace.location, minZoom = 15.0, animated = false)` instead of a zero-area `FitBounds`.
- [x] On `MapCameraPurpose.Main`, restoring an initial `MapCameraPosition` marks initial Places as already fitted so they do not overwrite the restored camera, and clearing all Place Categories (`places = emptyList()`) clears `lastFittedPlaces` without emitting a delayed `RestoreCamera`.
- [x] Android's `MapScreen` (`:feature:map`) and `PlaceCategoryScreen` (`:feature:place-category`) drive their MapLibre camera updates (and the "reset to places" action button) through the shared `MapCameraStateMachine` commands, centering at `maxOf(currentZoom, command.minZoom)` for `CenterOn` commands.
- [x] iOS's `MapLibreMapView` consumes the shared `MapCameraStateMachine` from `Shared`, and the duplicate Swift-only state machine implementation is removed (or reduced to a thin Swift adapter if needed for value-type ergonomics).
- [x] Unit tests in `:core:domain` (`commonTest`) cover all `MapCameraStateMachine` transitions on both Android JVM and iOS Simulator targets.

## Resolution

Implemented on `integration/shared-android-architecture-deepening` (`678afb5`, `ec91e26`, `c9ea153`, merged in `9ad1f87`).

- `MapCameraStateMachine`, `MapCameraPurpose`, `MapCameraPhase` and `MapCameraCommand` live in `:core:domain` with the full iOS behaviour ported and tested on the Android JVM and iOS simulator.
- Android `MapScreen` and `PlaceCategoryScreen` apply commands through `MapState.applyMapCameraCommands`: single/co-located Places center at zoom 15, the FAB re-fits through `fitPlaces`, and the saved camera is restored once so clearing categories no longer snaps back.
- iOS `MapLibreMapView` consumes the shared commands through SKIE; the Swift state machine and its duplicate test suite are deleted.
- The review pass made a non-animated `CenterOn` set the camera at exactly `minZoom` without animating and added the saved-camera-after-fit regression test.
