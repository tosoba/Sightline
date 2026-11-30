# 03: Add iosAppTests unit-test target and extract pure Map camera transition state machine

**What to build:** Add a fast `iosAppTests` (`bundle.unit-test`) target to the iOS XcodeGen project and extract the twelve mutable flags and string fingerprints out of the MapLibre view coordinator into a pure value-type `MapCameraStateMachine` with zero UIKit or MapLibre dependencies. The state machine takes style-load events, `Place` lists (compared by `Equatable` value identity), restored `MapCameraPosition`, and focused `GeoLocation` coordinates, and emits deterministic `MapCameraCommand` values for the thin MapLibre coordinator adapter to execute.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] The iOS project specification defines an `iosAppTests` (`bundle.unit-test`) target hosted by `iosApp` that builds and runs via `xcodebuild test -only-testing:iosAppTests`.
- [x] A pure value-type `MapCameraStateMachine` models the camera lifecycle (`awaitingStyle` vs. ready with initial-restore and last-fitted Place tracking) and emits explicit commands:
```swift
// State machine shape (from architectural design)
enum MapCameraPhase: Equatable {
    case awaitingStyle
    case ready(hasRestoredInitialCamera: Bool, lastFittedPlaces: [Place]?)
}

enum MapCameraCommand: Equatable {
    case restoreCamera(MapCameraPosition)
    case fitBounds(south: Double, west: Double, north: Double, east: Double)
    case centerOn(GeoLocation, minZoom: Double, animated: Bool)
}
```
- [x] Before the map style finishes loading, incoming `lastMapPosition`, `places`, and `focusedCoordinate` updates are queued without emitting commands.
- [x] On style load for the main map: if a persisted `MapCameraPosition` is present and not yet restored, the state machine emits `.restoreCamera` and marks the current `places` as already fitted so the initial Places load does not overwrite the restored camera; otherwise it fits the current `places` if non-empty.
- [x] When `places` change after style load (compared using `Place` value equality rather than string-concatenated fingerprints): if `places.count == 1` or `GeoBounds.paddedAround` spans less than `1e-5` degrees in both latitude and longitude, the state machine emits `.centerOn(firstPlace.location, minZoom: 15, animated: false)`; otherwise it emits `.fitBounds(...)`.
- [x] When `focusedCoordinate` changes to a new coordinate, the state machine emits `.centerOn(focus, minZoom: 15, animated: true)` once per distinct coordinate.
- [x] Camera-change persistence reporting (`canReportCameraChange`) is enabled only for the main map purpose after the style is loaded and initial camera restoration or Place fitting has occurred.
- [x] The MapLibre view coordinator acts as a thin `MLNMapViewDelegate` adapter that feeds events into `MapCameraStateMachine` and executes the returned commands on `MLNMapView`.
- [x] Unit tests in `iosAppTests` cover all `MapCameraStateMachine` transitions (queued pre-style inputs, initial camera restore skipping first bounds fit, subsequent Place bounds fitting, single-Place and co-located degenerate bounds centering at zoom 15, Place Category focus centering, and camera-persistence gating).

## Comments

2026-11-30 - Resolved on `integration/architecture-deepening`.

Added the `iosAppTests` (`bundle.unit-test`) target to `project.yml` and the scheme, with sources in `iosApp/Tests`. Extracted `MapCameraStateMachine` (`MapCameraPhase`, `MapCameraCommand`) with no UIKit or MapLibre imports; `MapLibreMapView.Coordinator` is now a thin `MLNMapViewDelegate` adapter that executes returned commands.

Commit: `c8149e3`.
Verification: 12 `MapCameraStateMachineTests` cover queued pre-style input, one-time camera restore, skipping the initial bounds fit, later Place fitting, degenerate single/co-located bounds centering, category focus, and camera-persistence gating. Note: the simulator destination needs `OS=18.6`; bare `iPhone 16` resolves to a runtime without that device.
