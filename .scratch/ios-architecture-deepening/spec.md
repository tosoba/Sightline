# Spec: iOS Architecture Deepening, State Flow Consolidation, and Correctness Hardening

Status: resolved

## Problem Statement

While Sightline's cross-platform modules share core Place discovery and AR math, the iOS application (`iosApp`) and its seams with the shared KMP modules still exhibit five architectural and correctness issues:

1. **Fragmented AR Marker frame orchestration and production Place altitude corruption**:
   To produce a single frame of AR Markers, the iOS AR camera model manually orchestrates five separate shared AR modules in sequence - orientation tracking, adaptive card layout calculation, Marker Slot session assignment, 3D-to-2D projection through a shallow pass-through wrapper, and centered rectangle calculation - only to discard the projected vertical bounds and overwrite them with the assigned Marker Slot vertical coordinate.
   The iOS camera model also re-implements the 45-degree pitch limit check locally in degrees instead of using the shared `Orientation.pitchWithinLimit` property.
   Worst of all, when building projection candidates, the production camera model unconditionally applies simulator synthetic altitude offsets (`+10 m` or `-4 m` parsed from the trailing integer of a Place identifier) to every live OpenStreetMap Place, shifting real AR Markers vertically in production.

2. **Leaked User Location authorization and system service policy across four modules**:
   The shared Place discovery coordinator owns the `LocationProvider`, yet it ignores `authorizationState` and only partially handles `isLocationEnabled()`.
   To compensate, the iOS umbrella facade leaks raw `authorizationState` and `locationEnabled` flows past the coordinator into Swift.
   The iOS observable model and the Places & Location sheet both independently check for denied or restricted authorization to auto-disable `userLocationEnabled`, spawn unstructured background tasks on every foreground transition to re-collect `locationEnabled`, and mirror sixteen individual properties from `PlacesUiState` into duplicate `@Observable` fields.

3. **Circular view-driven input diffing, main-thread camera stop stalls, and cross-thread renderer data races**:
   Although the iOS AR camera model holds a reference to the shared places model, it never observes it directly.
   Instead, the SwiftUI camera view packs ten environment and model values into an intermediate `Equatable` struct on every view evaluation and runs a manual synchronization method in `.onChange` to call zero-argument notification methods on the camera model, which then reaches back into the places model.
   Meanwhile, stopping the camera capture session blocks `@MainActor` synchronously via `sessionQueue.sync` during tab switches and app backgrounding, the Metal renderer mutates its non-thread-safe blur animator and stencil hole rectangles from `@MainActor` while reading them unsynchronized on the Metal draw loop, and calling `freezeBlur` silently wipes the appearance-derived contrasting color tint.

4. **Untestable MapLibre coordinator flag soup**:
   The MapLibre view coordinator multiplexes both the main discovery map (which restores and persists the camera position) and the Place Category detail map (which focuses individual Places without overwriting the saved camera) across twelve mutable flags and string-concatenated Place fingerprints inside `MLNMapViewDelegate` callbacks.
   The ordering invariants - such as skipping the first Place bounds fit after restoring a persisted camera, or falling back to a fixed zoom level when a single Place produces a degenerate bounding box - are trapped inside imperative UIKit delegate methods with zero unit test coverage.

5. **Shallow micro-files and user-visible copy bypassing the shared resource seam**:
   Two single-purpose 8-line Swift files sit in separate directories for a single computed property and a single `UIApplication` call.
   At the same time, more than fifteen user-visible strings across the iOS main screen, Places & Location sheet, Place Category cards, and AR camera screen are hardcoded as English string literals in Swift, bypassing the shared `:core:resources` module mandated by ADR-0001.

## Solution

Deepen the shared AR and Place discovery seams, eliminate circular and duplicated state management in `iosApp`, fix the production AR altitude, threading, and main-thread blocking bugs, extract a testable Map camera state machine, and complete the ADR-0001 shared resource migration while introducing a fast iOS unit-test target:

1. **Deepen AR Marker frame evaluation into a single `:core:ar` scene session**:
   Consolidate orientation tracking, `pitchWithinLimit` gating, adaptive card layout calculation, Marker Slot session caching and page-following, 3D-to-2D projection, vertical Marker Slot positioning, viewport clipping, distance sorting, and 3-page sliding picker window calculation behind a single stateful scene module in `:core:ar`.
   Delete the shallow `ArProjection` pass-through wrapper, and gate synthetic altitude offsets strictly on synthetic camera mode so live OpenStreetMap Places always project at true altitude.

2. **Fold User Location authorization and service availability into `PlacesCoordinator` and `PlacesUiState`**:
   Have `PlacesCoordinator` observe `locationProvider.authorizationState` and `locationProvider.isLocationEnabled()` directly, enforce the auto-disable invariant for `userLocationEnabled` when authorization is denied/restricted or location services are off, and publish `authorization` and `isLocationServicesEnabled` inside `PlacesUiState`.
   Remove the raw location flows from `SightlineShared`, delete duplicate denial checks and unstructured task spawning from Swift, and simplify `NearbyPlacesModel` to expose `PlacesUiState` directly alongside domain query and intent methods.

3. **Observe Place state directly in `ARCameraModel`, isolate live vs. synthetic adapters, and fix concurrency**:
   Have `ARCameraModel` observe `NearbyPlacesModel` directly on `@MainActor` and delete the circular `ARCameraInput` diffing layer from `ARCameraScreen`.
   Separate live hardware capture/motion from synthetic simulator feeds behind a clean two-adapter seam, make camera capture shutdown asynchronous on `sessionQueue` so tab switches never stall the main thread, synchronize all shared state between `@MainActor` and `MTKViewDelegate.draw(in:)` under the renderer's lock, and preserve the contrasting color tint across `freezeBlur`.

4. **Extract a pure Map camera transition state machine**:
   Replace the MapLibre coordinator's mutable boolean flags and string fingerprints with a pure value-type state machine that takes style-load events, `Place` collections (compared by value equality), restored camera positions, and focused Place coordinates, and returns explicit camera commands for the thin `MLNMapView` adapter to execute.

5. **Complete ADR-0001 shared resource parity, delete shallow micro-files, and add an `iosAppTests` unit test target**:
   Move all remaining user-visible copy in `iosApp` into `:core:resources` (`strings.xml`), fold the single-expression `PlaceCategory+Display` and `AppSettings` files into the shared Swift extensions module, and add a fast `iosAppTests` unit-test target to `project.yml`.

## User Stories

1. As an iOS user viewing the AR camera in the real world, I want real OpenStreetMap Places to be projected at my actual altitude without synthetic test offsets, so that AR Markers align accurately with the physical horizon.
2. As an iOS user tilting my phone above or below 45 degrees from upright, I want the AR camera to blur the feed, hide AR Markers, and display the hold-upright hint using the exact same pitch threshold as Android, so that AR Marker projection never distorts at extreme tilt angles.
3. As an iOS or iPad user rotating my device or moving across the 10-meter Active Location threshold, I want AR Marker card sizing, Marker Slot row/page assignment, page-following, and the 3-page sliding picker window to be computed by one unified AR scene module, so that AR Markers stack and paginate deterministically.
4. As an iOS user who revokes location permission or turns off system location services while User Location is enabled, I want the app to automatically turn off `userLocationEnabled` through a single domain policy in `PlacesCoordinator`, so that my location state never gets stuck in an enabled-but-unauthorized state.
5. As an iOS user tapping "Use my location" when location access is denied, restricted, or disabled at the system level, I want the Places & Location sheet to immediately present the location settings alert based on the consolidated `PlacesUiState`, so that I am guided to Settings to restore access.
6. As an iOS user returning from the iOS Settings app after enabling location services or granting camera permission, I want the app to refresh location availability through `PlacesCoordinator` and resume live AR camera capture cleanly, so that I do not need to restart the app.
7. As an iOS user switching between the AR Camera tab and the Map tab, I want the camera capture session to stop asynchronously on its session queue without blocking the main thread, so that tab transitions feel instant and never hitch.
8. As an iOS user opening the Places & Location sheet over the AR camera in dark or light mode, I want the Metal blur animation, contrasting color mix, and stencil hole cutouts for AR Markers to synchronize safely across the main thread and render thread, so that the camera view never flickers, drops tint, or crashes from a data race.
9. As an iOS user opening the Map tab when a saved camera position exists, I want the map to restore my last camera position once and skip the initial automatic Place bounds fit, so that my saved map viewport is not immediately overwritten by already-loaded Places.
10. As an iOS user toggling a Place Category while on the Map tab, I want the map to fit the updated Places with edge padding when two or more distinct coordinates exist, or center at zoom level 15 when only a single Place or co-located Places exist, so that the map never zooms to an unreadable maximum scale.
11. As an iOS user drilling down into a Place Category detail screen and tapping a Place row, I want the category map to pan and zoom to at least zoom level 15 on that Place without overwriting my persisted main-map camera position.
12. As an iOS user typing in the Custom Location search field in the Places & Location sheet, I want the text field to bind directly to the model's Custom Location address without desynchronized duplicate state variables, so that clearing, typing, selecting a result, or cancelling always reflects the true domain state.
13. As an iOS or Android user, I want every user-visible string on the main screen, Places & Location sheet, Place Category cards, and AR camera screen to come from the shared `:core:resources` bundle, so that copy is 100% consistent across platforms and ready for localization.
14. As a developer maintaining the AR subsystem, I want one deep AR scene module in `:core:ar` that takes raw sensor, viewport, Screen Rotation, Active Location, and Place inputs and outputs ready-to-render AR Marker placements and pagination state, so that I can test the entire AR placement pipeline in KMP `commonTest` without launching an iOS simulator UI test.
15. As a developer maintaining `iosApp`, I want an `iosAppTests` unit-test target in `project.yml` that runs in seconds against the Map camera state machine and iOS presentation models, so that I can verify iOS logic without waiting for 90-second network-dependent XCUITests.

## Implementation Decisions

### 1. Deep AR Marker Scene Session in `:core:ar`

- Introduce a single stateful, main-thread-confined AR scene module in `:core:ar` (`commonMain`) that composes `ArOrientationTracker`, `Orientation.pitchWithinLimit`, `MarkerLayoutCalculator`, `MarkerSlotSession`, `MarkerProjection` (and centered `markerRect`), and `MarkerPageWindow`.
- The scene module's interface accepts:
  - Layout configuration (`MarkerLayoutConfig`) and corner radius.
  - Viewport dimensions (`widthPx`, `heightPx`) and usable insets (`usableWidth`, `usableHeight`, `topInset`).
  - `ScreenRotation` and device `RotationMatrix` (or `Orientation`).
  - `povLocation: GeoLocation?`, candidate Places (with optional per-item altitude offset applied only by synthetic test adapters, never by default on domain `Place`s), and an `isObscured: Boolean` flag.
  - Page selection intent (`selectPage(page: Int): Boolean`).
- Each frame evaluation returns an immutable frame snapshot containing:
  - Current `Orientation` and `pitchOutOfRange: Boolean` (derived from `!orientation.pitchWithinLimit`).
  - Computed `MarkerLayoutGeometry` (`markerWidth`, `markerHeight`, `divisor`, `rows`).
  - Pagination state: `currentPage: Int`, `totalPages: Int`, and `pageWindow: List<Int>` (via `MarkerPageWindow` with `maxVisiblePages = 3`).
  - Ordered visible `placements` (sorted ascending by distance from `povLocation`, filtered to `currentPage`, `projected.isInFront && projected.isDrawn`, and vertical viewport bounds `maxY > 0 && minY < viewportHeight`, with horizontal position from 3D projection and vertical center from `MarkerSlot.y`).
- Delete the shallow `ArProjection` wrapper class in `:core:ar` once `ARCameraModel` and tests migrate to the deepened scene module (keeping `MarkerProjection` as an internal building block of `:core:ar`).
- Fix the production Place altitude bug: remove `ARCameraSyntheticFixtures.altitudeOffset(for:)` from the production `Place` candidate path so real OpenStreetMap Places retain `camera.altitude` (0 m relative offset), and apply synthetic altitude offsets exclusively when running with synthetic fixtures.

### 2. Unified User Location Authorization and Service Availability in `PlacesCoordinator`

- Expand `PlacesUiState` in `:core:domain` (`commonMain`) to include:
  - `authorization: LocationAuthorization = LocationAuthorization.NotDetermined`
  - `isLocationServicesEnabled: Boolean = true`
  - Computed helper or state flag `isLocationDenied: Boolean` (`authorization == Denied || authorization == Restricted`).
- Inside `PlacesCoordinator`, observe both `locationProvider.authorizationState` and `locationProvider.isLocationEnabled()`:
  - Whenever `authorizationState` transitions to `Denied` or `Restricted` while `userLocationEnabled` is `true`, automatically disable `userLocationEnabled` and persist `setUserLocationEnabled(false)` (mirroring the existing behavior when `isLocationEnabled()` is `false`).
  - When `refreshLocationSettings()` is called (such as on iOS `scenePhase == .active`), re-collect `locationProvider.isLocationEnabled()` inside `PlacesCoordinator` and update `PlacesUiState.isLocationServicesEnabled`.
- Remove the leaky `val authorizationState: Flow<LocationAuthorization>` and `val locationEnabled: Flow<Boolean>` properties from `SightlineShared` in `:shared` (`iosMain`).
- Simplify `NearbyPlacesModel` in `iosApp`:
  - Replace the 16 individual mirrored stored properties, `observeAuthorization()`, and the unstructured `locationEnabledTask` in `refreshLocationServices()` with a single `private(set) var state = PlacesUiState()` updated from a single `observe()` loop over `coordinator.state` (plus thin computed accessors or direct `state` access for views).
  - Remove the duplicate `if model.authorization == .denied || model.authorization == .restricted` auto-disable block in `PlacesSheet.onAppear`, relying entirely on `PlacesCoordinator`.
  - Simplify `PlacesSheet` search text binding to read from `model.customLocationAddress` and write via `model.setCustomLocationAddress(_:)` without maintaining a duplicate `@State private var searchText` synchronization loop.
  - Make `SightlineShared`'s constructor accessible to tests (or provide a factory accepting custom/fake repositories and location provider) so Swift unit tests can instantiate `NearbyPlacesModel` with deterministic fakes.

### 3. Direct Observation, Hardware Seam, and Thread Safety in `ARCamera`

- Delete `ARCameraInput` and the 40-line `synchronize(_:from:to:)` method in `ARCameraScreen`.
- Have `ARCameraModel` observe `NearbyPlacesModel` directly on `@MainActor` (or receive updates through a continuous observation loop tied to its active lifecycle) so changes to `allPlaces` or `activeLocation` automatically trigger frame recomputation without round-tripping through `ARCameraScreen`.
- Extract a narrow camera & motion feed seam between `ARCameraModel` and hardware:
  - Live adapter: wraps `ARCameraCapture` (`AVCaptureSession`), `ARCameraMotion` (`CMMotionManager`), and `ARWindowOrientationObserver`.
  - Synthetic/test adapter: provides synthetic texture, scripted `ARScriptedAttitude` poses, and simulated unavailability without touching `AVCaptureDevice` or `CMMotionManager`.
- Fix `ARCameraCapture.stop()` main-thread blocking:
  - Replace `sessionQueue.sync` in `stop()` with `sessionQueue.async` so stopping capture when switching tabs or backgrounding never blocks `@MainActor`.
- Fix `ARCameraRenderer` cross-thread data races and animator reset leak:
  - Protect `holeRects`, `holeFillStyle`, `frozenFrame`, `contrastingColor`, and `ArBlurAnimator` mutations/reads under `cameraLock` (snapshotting frame uniforms and hole rects under lock at the beginning of `draw(in:)`).
  - Inside `ARCameraRenderer.freezeBlur(strength:)`, preserve and re-apply the stored contrasting RGB color internally after resetting `ArBlurAnimator` so callers do not have to work around `ArBlurAnimator.reset()` clearing its color state.

### 4. Pure Map Camera Transition State Machine

- Extract a pure, value-type `MapCameraStateMachine` (or `MapViewportController`) in `iosApp/Sources/Map/` with no UIKit or MapLibre imports.
- Encode the camera lifecycle explicitly:

```swift
// State machine shape (from architectural design)
enum MapCameraPhase: Equatable {
    case awaitingStyle
    case ready(hasRestoredInitialCamera: Bool, lastFittedPlaceIDs: [String]?)
}

enum MapCameraCommand: Equatable {
    case restoreCamera(MapCameraPosition)
    case fitBounds(south: Double, west: Double, north: Double, east: Double)
    case centerOn(GeoLocation, minZoom: Double, animated: Bool)
}
```

- The state machine enforces all camera invariants deterministically:
  - While in `.awaitingStyle`, caches incoming `lastMapPosition`, `places`, and `focusedCoordinate` without emitting commands.
  - On style load for `.main` purpose: if a `lastMapPosition` is available and has not been restored yet, emits `.restoreCamera(position)` and records the current Place IDs as already fitted so the initial Places load does not overwrite the restored camera; otherwise fits the current Places if non-empty.
  - On subsequent Place list changes (when Place IDs/coordinates differ from `lastFittedPlaceIDs`): computes `GeoBounds.companion.paddedAround(places:percentageIncrease: 0.1)`; if `places.count == 1` or the bounds span is degenerate (`north - south < 1e-5 && east - west < 1e-5`), emits `.centerOn(firstPlace.location, minZoom: 15, animated: false)`, else emits `.fitBounds(...)`.
  - On `focusedCoordinate` change (for `.category` purpose): emits `.centerOn(focus, minZoom: 15, animated: true)` once per distinct coordinate.
  - Gates `onCameraChanged` reporting so user/programmatic region changes only persist on `.main` after the style has loaded and initial camera restoration or Place fitting has occurred.
- Reduce `MapLibreMapView.Coordinator` to a thin `MLNMapViewDelegate` adapter that feeds delegate and `updateUIView` events into `MapCameraStateMachine` and executes the returned `[MapCameraCommand]` on `MLNMapView`.

### 5. Shared Resource Parity (ADR-0001), Micro-File Cleanup, and `iosAppTests` Target

- Add all missing user-visible strings currently hardcoded in `iosApp` to `:core:resources` (`core/resources/src/commonMain/moko-resources/base/strings.xml`), using positioned placeholders (`%1$d`, `%1$s`) where needed per ADR-0001:
  - Main screen summary & navigation: `"Places & Location"`, `"1 category"`, `"%1$d categories"`, `"My location"`, `"Set location"`, `"Done"`.
  - Places & Location sheet and cards: `"No locations found."`, `"Not selected"`, `"Loading..."`, `"Location access is off"`, `"Enable location access in Settings to use your current location."`, `"© OpenStreetMap contributors"`.
  - Map and AR camera status/hints: `"Hold the phone upright to see places"`, `"Camera access denied"`, `"Camera unavailable"`, `"Enable camera access in Settings to see the live AR view."`, `"No places in this category"`, `"Selecting a category in Places & Location loads nearby places"`, `"Loading nearby places..."`.
- Delete `iosApp/Sources/Places/PlaceCategory+Display.swift` and `iosApp/Sources/App/AppSettings.swift`, folding `PlaceCategory.title` and `AppSettings.open()` into `iosApp/Sources/Shared/SharedResources+SwiftUI.swift` (or an app-level UI extension in `Shared/`).
- Add an `iosAppTests` (`bundle.unit-test`) target in `iosApp/project.yml` hosted by `iosApp` so standard XCTest / Swift Testing suites can test `MapCameraStateMachine`, `NearbyPlacesModel`, and `ARCameraModel` directly.

## Testing Decisions

- **What makes a good test**:
  Tests verify observable outputs and commands at module interfaces using in-memory data and fake adapters, never reflection or private property inspection.
  Cross-platform state machines (`:core:ar` and `:core:domain`) are tested in KMP `commonTest` so every test runs on both the JVM and the iOS Simulator; iOS-specific presentation logic is tested in the new `iosAppTests` unit-test target; XCUITests remain as end-to-end smoke verification.

- **Seam 1 - Deep AR Marker scene session (`:core:ar/src/commonTest`)**:
  - Test the new AR scene session module across the full pipeline: orientation matrix update -> `pitchWithinLimit` gating -> `MarkerLayoutCalculator` sizing -> `MarkerSlotSession` slot assignment & page-following -> `MarkerProjection` 3D-to-2D projection -> vertical `MarkerSlot.y` placement & viewport clipping -> distance sorting -> `MarkerPageWindow` 3-page window.
  - Verify that real `Place` inputs receive zero synthetic altitude offset, that extreme pitch angles (`> 45°`) or `isObscured = true` suppress placements and flag blur, and that Screen Rotation and 10-meter Active Location thresholds preserve or reassign Marker Slots deterministically.
  - Prior art: `core/ar/src/commonTest/.../layout/MarkerSlotSessionTest.kt`, `MarkerLayoutCalculatorTest.kt`, `ArOrientationTrackerTest.kt`, `MarkerProjectionTest.kt`.

- **Seam 2 - `PlacesCoordinator` location authorization & service availability (`:core:domain/src/commonTest`)**:
  - Extend `PlacesCoordinatorTest` using `FakeLocationProvider` to verify:
    - `PlacesUiState.authorization` and `PlacesUiState.isLocationServicesEnabled` reflect `LocationProvider` emissions.
    - Transitioning `authorizationState` to `Denied` or `Restricted` while `userLocationEnabled` is `true` automatically sets `userLocationEnabled` to `false` in both `PlacesUiState` and `UserPreferencesRepository`.
    - Calling `refreshLocationSettings()` re-evaluates `isLocationEnabled()` and updates `PlacesUiState.isLocationServicesEnabled`.
  - Prior art: `core/domain/src/commonTest/.../places/PlacesCoordinatorTest.kt` and `shared/src/iosTest/.../SightlineSharedTest.kt`.

- **Seam 3 - iOS Map camera state machine & presentation models (`iosApp/Tests` via `iosAppTests` target)**:
  - Unit-test `MapCameraStateMachine` across all transitions:
    - Queueing camera restore and Places while `awaitingStyle`, then emitting `.restoreCamera` on style load and skipping the initial Places bounds fit.
    - Emitting `.fitBounds` when Places change after initial restore or when no saved camera exists.
    - Emitting `.centerOn(..., minZoom: 15)` when a single Place or co-located Places produce degenerate bounds.
    - Emitting `.centerOn(..., minZoom: 15, animated: true)` for `.category` focus changes without emitting camera-persistence events.
  - Unit-test `ARCameraModel` with the synthetic/test adapter and `ARCameraRenderer` contrasting-color preservation across `freezeBlur`.

- **Seam 4 - End-to-end build & UI verification (`:shared:iosSimulatorArm64Test`, Android tests, iOS XCUITests)**:
  - Run `./gradlew check` (or `./gradlew testAndroidHostTest iosSimulatorArm64Test assembleDebug`) to verify all KMP and Android suites pass with the new `:core:ar`, `:core:domain`, and `:core:resources` changes.
  - Regenerate `iosApp/Sightline.xcodeproj` with `xcodegen`, run `iosAppTests`, and run `SmokeUITests`, `MapPageUITests`, and `IPadAdaptiveUITests` to confirm zero regressions in user-facing flows or accessibility identifiers.

## Out of Scope

- Changing the visual design, layout aesthetics, or user-facing feature set of either the iOS or Android app.
- Replacing SwiftUI, MapLibre Native, or the Metal blur renderer on iOS with Compose Multiplatform.
- Rewriting Android's `ARView` / `ARMarkerRenderer` canvas drawing pipeline beyond optional adoption of the deepened `:core:ar` scene module.

## Further Notes

- When adding strings to `:core:resources/src/commonMain/moko-resources/base/strings.xml`, preserve existing accessibility identifiers in `iosApp` so all XCUITest selectors continue to match without modification.
- Remember ADR-0001's format-string rule: always use positioned placeholders (`%1$d`, `%1$s`) in `strings.xml`.
