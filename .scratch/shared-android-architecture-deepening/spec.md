# Spec: Shared and Android Architecture Deepening, State Consolidation, and Test Seam Hardening

Status: ready-for-agent

## Problem Statement

Although Sightline recently unified its Place discovery coordinator and AR scene session for iOS, the shared Kotlin Multiplatform modules, Android presentation and AR rendering stack, and test suites still suffer from six structural and logical correctness problems:

1. **Fragmented Place discovery state and dropped pre-location Place Category toggles**:
   The shared Place discovery coordinator exposes twelve legacy fine-grained state streams alongside its consolidated UI state snapshot even though neither the Android app nor the iOS app reads any of the twelve streams.
   Internally, the coordinator splits category state across a map of Place Category states and an unguarded mutable set of active categories.
   Because of this split, toggling a Place Category on before an Active Location is available enters a loading state for one second and then silently deletes the category from the active set instead of retaining the user's selection and fetching once the Active Location resolves.
   Meanwhile, the iOS framework facade re-exposes a multi-dependency constructor solely so an iOS-only test suite can instantiate four duplicate fake adapters and re-run seven tests already covered in the domain test suite.

2. **Android AR rendering bypassing the shared AR scene session**:
   The cross-platform AR module (`:core:ar`) contains a complete, tested AR scene session (`ArSceneSession`), orientation tracker (`ArOrientationTracker`), and blur animator (`ArBlurAnimator`) in `commonMain`, yet only the iOS app uses them.
   Android still runs a separate legacy stack that mutates a shared `Orientation` data class instance in place on every sensor event, mutates screen coordinates and distances directly on wrapper objects, and computes adaptive AR Marker layout geometry only once at renderer construction time from initial display metrics—so rotating or resizing the Android window never recalculates card dimensions or row counts.
   The Android AR module also carries dead compass-mode, touch hit-testing, and off-by-one paging state wrappers.

3. **Hypothetical repository seams and untested data-layer mapping**:
   The network and preference repository implementations in `:core:data` sit between mocked repository interfaces in `:core:domain` and low-level HTTP/storage tests in `:api:photon` and `:core:datastore`.
   As a result, the actual production data logic—OpenStreetMap tag expansion, Place ID and Custom Location address deduplication, meter-to-kilometer radius conversion, and partial-null preference field validation—has zero test coverage, while two separate test suites maintain their own hand-rolled fake repository implementations.
   Furthermore, the 87-line Photon HTTP module lives in a separate `:api:photon` Gradle module that forces internal GeoJSON wire types to be public across module boundaries for a single consumer.

4. **Android map camera zero-area bounds bug and initial-restore race**:
   On iOS, a pure Map camera state machine guards against single-Place and co-located zero-area bounding boxes and prevents initial Place loads from clobbering a restored Map camera position.
   On Android, the map screen embeds ad-hoc effect flags that pass a degenerate zero-area bounding box (`west == east`, `south == north`) directly to MapLibre whenever a Place Category returns a single Place, and leaves the initial-restore flag false whenever Places are non-empty on first composition—causing the map camera to unexpectedly snap back to the old saved position if the user later toggles all Place Categories off.

5. **Drifted Android string resources and dead location settings interfaces**:
   Despite ADR-0001 mandating that all user-visible copy live in `:core:resources` so Android and iOS cannot drift, Android still maintains four local `strings.xml` files with duplicated or drifted copy (including a different OpenStreetMap attribution string and separate camera and location permission dialogs), while `:core:common` retains an unused `LocationSettingsState` model and `checkLocationSettings()` method on `LocationProvider`, plus a dead `LoadingState` model in `:core:model`.

6. **Redundant iOS AR scene recomputations on unrelated state emissions**:
   On iOS, the observable Places model overwrites its entire state property on every emission of the consolidated `PlacesUiState`—including when the user types in the Custom Location search bar, when reverse geocoding completes, or when the Map camera settles.
   Because the iOS AR camera model watches the Places model through a manual recursive `withObservationTracking` loop over properties derived from that single state value, every unrelated state emission triggers a full AR scene recomputation.

## Solution

Deepen the shared domain, data, map, and AR modules so both Android and iOS run on the exact same tested state machines, replace duplicated hand-rolled test fakes with tests at real transport and storage seams, and eliminate the logical bugs in pre-location Place Category toggling, Android AR viewport resizing, Android single-Place map fitting, and iOS AR input observation:

1. **Deepen `PlacesCoordinator` around a single `state` interface and retain pre-location Place Category selections**:
   Remove the twelve unused fine-grained `StateFlow` properties from `PlacesCoordinator` so `state: StateFlow<PlacesUiState>` and the intent methods form its sole interface.
   Unify category tracking so toggling a Place Category on when `activeLocation` is `null` keeps the category active in `Loading` state and automatically fetches its Places as soon as `activeLocation` becomes non-null.
   Have the Android and iOS dependency graphs provide `PlacesCoordinator` directly, and slim `:shared`'s iOS test suite to a lightweight smoke test without duplicate fake adapters.

2. **Drive Android AR rendering from the shared `ArSceneSession` and make `Orientation` immutable**:
   Change `Orientation` in `:core:ar` from mutable `var` properties to immutable `val` properties, and update Android's `OrientationManager` and `ARView` / `ARMarkerRenderer` to evaluate frames through the shared `ArSceneSession` (dynamically recalculating `MarkerLayoutGeometry` from the live viewport and insets on every frame).
   Remove the dead `OrientationManager.Mode.COMPASS` branch, unused `ARView.onMarkerPressed` hit-testing code, unused `ARMarker` mutable screen fields, and the off-by-one `MarkersPagingState` wrapper.

3. **Fold `:api:photon` into `:core:data` and test real repositories over Ktor `MockEngine` and in-memory `DataStore`**:
   Merge the three files of `:api:photon` into `:core:data`, making `PhotonApi` and the GeoJSON wire models `internal` to `:core:data`.
   Test `PlacesNetworkRepository`, `AddressNetworkRepository`, and `UserPreferencesLocalRepository` directly in `:core:data` (`commonTest`) using Ktor's `MockEngine` and an in-memory `Storage<UserPreferences>` adapter, and remove the duplicate distance-formatting test file in `:core:common`.

4. **Move `MapCameraStateMachine` into shared KMP code and adopt it on Android and iOS**:
   Port the pure `MapCameraStateMachine` (`MapCameraPhase`, `MapCameraCommand`, `MapCameraPurpose`) into shared Kotlin code (`:core:domain` or `:core:model`) and drive both Android's `MapScreen` / `PlaceCategoryScreen` and iOS's `MapLibreMapView` from its commands so single-Place and co-located results center at minimum zoom 15 and initial camera restoration never misfires when categories are cleared.

5. **Complete ADR-0001 shared resource migration on Android and delete dead models**:
   Migrate all remaining user-visible Android strings from local `strings.xml` files into `:core:resources` (`MR.strings`), delete the unused `LoadingState` interface in `:core:model`, and delete the unused `LocationSettingsState` type and `LocationProvider.checkLocationSettings()` declaration in `:core:common`.

6. **Deliver distinct AR inputs on iOS and drop the single-adapter `PlacesProviding` protocol**:
   Ensure `ARCameraModel` only recomputes the AR scene when `allPlaces` or `activeLocation` actually changes, and remove the single-consumer `PlacesProviding` protocol and recursive `observationGeneration` tracking loop.

## User Stories

1. As a user who toggles one or more Place Categories on before my User Location fix arrives or before I finish picking a Custom Location, I want my selected Place Categories to stay active in a loading state and automatically fetch Places as soon as my Active Location becomes available, so that my selections are not silently discarded after one second.
2. As a user who switches from a valid Active Location to an unsettled location (such as enabling User Location before GPS locks or editing the Custom Location search query) and then resolves a new Active Location, I want all previously active Place Categories to automatically refetch for the new Active Location, so that my category selections persist across location changes.
3. As an Android user rotating my phone between portrait and landscape or resizing the app window in split-screen mode while viewing the AR camera, I want AR Marker card width, card height, row count, and Marker Slot assignments to recalculate dynamically for the new viewport dimensions, so that AR Markers never render with stale portrait dimensions in landscape.
4. As an Android user viewing the AR camera, I want sensor orientation updates to emit immutable `Orientation` values and drive the shared `ArSceneSession`, so that AR Marker projection, 45-degree pitch gating, Marker Slot pagination, and distance sorting behave identically to iOS.
5. As an Android user paging through stacked AR Markers on the camera preview, I want the page picker to receive `currentPage`, `totalPages`, and `pageWindow` directly from the shared AR scene frame without off-by-one `maxPage` conversions, so that pagination is consistent across platforms.
6. As an Android user viewing the Map tab when a Place Category returns only a single Place or multiple Places at the exact same coordinates, I want the map camera to center on that coordinate at zoom level 15 instead of attempting to fit a zero-area bounding box, so that the map animates smoothly to a readable street-level zoom.
7. As an Android user opening the app when Places are already loaded or loading and then later toggling off all active Place Categories on the Map tab, I want the map camera to remain at my current viewport rather than unexpectedly snapping back to an old saved camera position, so that clearing categories does not hijack the map camera.
8. As an Android user opening the app with a saved Map camera position from a previous session, I want the Map tab to restore my saved position once and not immediately overwrite it with the initial Place bounds fit, matching iOS behavior.
9. As an Android user tapping a Place row on the Place Category detail screen, I want the category map to center on that Place at a minimum zoom level of 15 without affecting my saved main-map camera position.
10. As an Android user viewing the OpenStreetMap attribution, camera permission prompts, location permission prompts, location-disabled dialogs, and search radius picker, I want all user-visible copy to come from the shared `:core:resources` bundle per ADR-0001, so that Android and iOS never display conflicting attribution or permission text.
11. As an iOS user typing in the Custom Location search field, panning the map, or receiving a reverse-geocoded User Location address while the AR camera is active, I want the AR camera model to ignore `PlacesUiState` emissions where `allPlaces` and `activeLocation` have not changed, so that the AR scene does not perform redundant frame recomputations.
12. As a developer maintaining `PlacesCoordinator`, I want a single state output (`val state: StateFlow<PlacesUiState>`) and a single source of truth for active Place Categories, so that callers and tests interact with one cohesive interface without twelve redundant `StateFlow` properties.
13. As a developer maintaining `:core:data`, I want the Photon HTTP client and GeoJSON wire models encapsulated as `internal` types inside `:core:data` rather than exposed across a separate `:api:photon` Gradle module, so that wire-format details cannot leak outside the data module.
14. As a developer testing data persistence and network fetching, I want `PlacesNetworkRepository`, `AddressNetworkRepository`, and `UserPreferencesLocalRepository` tested directly against Ktor's `MockEngine` and an in-memory `Storage<UserPreferences>` adapter, so that OSM tag queries, Place ID and address deduplication, radius conversion, and partial-null preference decoding are verified by automated tests.
15. As a developer running the test suite, I want duplicate fake repository adapters and duplicate test cases removed from `:shared/iosTest` and `:core:common/commonTest`, so that every domain invariant and formatting rule has one authoritative test suite with high locality.

## Implementation Decisions

### 1. `PlacesCoordinator` Interface Pruning and Pre-Location Category Invariant (`:core:domain`, `:shared`, `:app`)

- Remove the 12 individual public `StateFlow` properties (`places`, `allPlaces`, `activeLocation`, `userLocation`, `userLocationAddress`, `customLocation`, `customLocationAddress`, `customLocationSearchResults`, `userLocationEnabled`, `searchRadius`, `lastMapPosition`, `error`) from `PlacesCoordinator`.
- Retain `val state: StateFlow<PlacesUiState>` and the public intent methods (`onTogglePlaceCategory`, `setUserLocationEnabled`, `setSearchRadius`, `setCustomLocationAddress`, `onCustomLocationSearchResultClick`, `cancelCustomLocationSearch`, `saveMapPosition`, `refreshLocationSettings`) as the complete interface of `PlacesCoordinator`.
- Replace the 12 separate `MutableStateFlow` properties and 3 intermediate snapshot classes (`PlaceStateSnapshot`, `LocationStateSnapshot`, `LocationAvailabilitySnapshot`) inside `PlacesCoordinator` with a single `private val _state = MutableStateFlow(PlacesUiState())` (exposing `val state: StateFlow<PlacesUiState> = _state.asStateFlow()`), or update state atomically so `state.value` is always immediately consistent on synchronous intent calls without requiring an intermediate `combine` collector coroutine.
- Fix the pre-location Place Category toggle bug:
  - When `onTogglePlaceCategory(category)` activates a `PlaceCategory` while `activeLocation == null`, keep `category` in `activeCategories` and set `places[category] = CategoryPlacesState.Loading`.
  - When `fetchCategory(category)` runs after the 1-second debounce (`CATEGORY_TOGGLE_DEBOUNCE`) and sees `activeLocation == null`, do **not** remove `category` from `activeCategories` or `places`; leave it in `CategoryPlacesState.Loading` waiting for `updateActiveLocation()` to trigger `refreshActiveCategories()` when a non-null `activeLocation` arrives.
  - When `activeLocation` transitions from non-null to `null` while categories are active, transition those active categories in `places` to `CategoryPlacesState.Loading` (or clear loaded `allPlaces` while preserving active categories) and refetch them automatically as soon as `activeLocation` becomes non-null again.
- Provide `PlacesCoordinator` from the dependency graph (`IosAppGraph` and Android `AppGraph` / `MainViewModel`), and simplify `SightlineShared` in `:shared` so `:shared/iosTest` does not maintain a duplicate 385-line copy of `PlacesCoordinatorTest` and its four fake adapters.

### 2. Shared `ArSceneSession` Adoption on Android and Immutable `Orientation` (`:core:ar`, `:feature:camera`)

- Make `Orientation` in `:core:ar` (`commonMain`) an immutable `data class`:
  - `data class Orientation(val pitch: Float = 0f, val roll: Float = 0f, val azimuth: Float = 0f)`
- Update Android's `OrientationManager` in `:core:ar` (`androidMain`):
  - Delete the unused `Mode.COMPASS` enum constant and `axisMode` property; always remap using the AR axes (`SensorManager.AXIS_X`, `SensorManager.AXIS_Z`).
  - Construct and emit a new immutable `Orientation` value (or feed the rotation matrix into `ArSceneSession` / `ArOrientationTracker`) instead of mutating a shared `Orientation` instance in place.
- Refactor Android's `ARView` and `ARMarkerRenderer` in `:core:ar` (`androidMain`) to delegate frame evaluation to `ArSceneSession` from `commonMain`:
  - Compute `usableWidth`, `usableHeight`, and `topInset` dynamically from the current view/canvas dimensions and window insets rather than freezing `layoutGeometry` once in `ARMarkerRenderer.init`.
  - Feed `ArSceneInput` (with `viewportWidthPx = canvas.width`, `viewportHeightPx = canvas.height`, `usableWidth`, `usableHeight`, `topInset`, `screenRotation`, `povLocation`, `places = places.map { ArScenePlace(it) }`, `isObscured = disabled`) into `ArSceneSession.evaluate(input)`.
  - Render the returned `ArSceneFrame.placements` (`ArScenePlacement`) on the Android `Canvas`, clipping to the area left of the side sheet in compact-height mode and publishing the drawn `RoundedRectF` list and pagination state (`currentPage`, `totalPages`, `pageWindow`) from the evaluated `ArSceneFrame`.
  - Preserve Android's distance filtering (`DEFAULT_MAX_RANGE_METERS * RANGE_MARGIN_MULTIPLIER` or active Place list) and `onSaveInstanceState` / `onRestoreInstanceState` page-following across configuration changes.
  - Delete dead code in `:core:ar/androidMain`: `ARView.onMarkerPressed`, `ARView.findNearestMarker`, `MarkersPagingState` (replacing its `maxPage = totalPages - 1` flow with `currentPage` and `totalPages` directly), and mutable `x`, `y`, `distance`, `isDrawn` fields on `ARMarker` (or delete `ARMarker` altogether in favor of `Place` and `ArScenePlacement`).

### 3. Fold `:api:photon` into `:core:data` and Test Repositories at Real Seams (`:core:data`, `:api:photon`, `:core:datastore`)

- Move `PhotonApi.kt`, `PhotonApiModule.kt`, and `GeoJson.kt` from `:api:photon` into `:core:data` (`commonMain`, under package `com.trm.sightline.core.data.photon` or `com.trm.sightline.api.photon`), and remove the standalone `:api:photon` module from `settings.gradle.kts` and build scripts.
- Mark `PhotonApi`, `FeatureCollection`, `Feature`, `Geometry`, `FeatureProperties`, and `FeatureMapper` as `internal` to `:core:data` so wire-level GeoJSON structures cannot leak outside `:core:data`.
- Move `PhotonApiTest` into `:core:data/src/commonTest` and expand `:core:data/src/commonTest` to test `PlacesNetworkRepository` and `AddressNetworkRepository` directly over Ktor's `MockEngine`:
  - Verify `PlacesNetworkRepository.fetchPlaces` expands all OSM tags for a `PlaceCategory`, converts `radiusMeters` to kilometers via `metresToKilometres`, maps GeoJSON features to `Place` domain models, and deduplicates features sharing the same `Place.id` across tag queries.
  - Verify `AddressNetworkRepository.getAddress` returns the formatted address of the first feature (or `null` when empty) and `AddressNetworkRepository.search` maps and deduplicates results by `CustomLocation.address`.
- Add unit tests for `UserPreferencesLocalRepository` in `:core:data/src/commonTest` backed by `createUserPreferencesDataStore` with an in-memory `Storage<UserPreferences>` test adapter:
  - Verify `getCustomLocation()` returns `null` when any of the 4 custom location fields is `null` and emits `CustomLocation` when `setCustomLocation` is called.
  - Verify `getLastMapPosition()` returns `null` when any of the 5 camera fields is `null` and emits `MapCameraPosition` when `setLastMapPosition` is called.
  - Verify `getSearchRadius()` defaults to `PlaceSearchRadius.OneKilometer` and updates via `setSearchRadius`.
  - Verify `getUserLocationEnabled()` defaults to `false`, updates via `setUserLocationEnabled`, and resets to defaults on `reset()`.
- Delete the duplicate distance-formatting test file in `:core:common` (`DistanceFormattingTest.kt` vs `NumberExtensionsTest.kt`), keeping a single comprehensive test file in `:core:common/src/commonTest`.

### 4. Shared `MapCameraStateMachine` in KMP (`:core:domain`, `:feature:map`, `:feature:place-category`, `iosApp`)

- Move `MapCameraStateMachine`, `MapCameraPhase`, `MapCameraCommand`, and `MapCameraPurpose` (`Main`, `Category`) into shared Kotlin code (`:core:domain` in `commonMain`, under `com.trm.sightline.core.domain.map`):

```kotlin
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
    val minZoom: Double = DEFAULT_FOCUS_ZOOM,
    val animated: Boolean,
  ) : MapCameraCommand
}
```

- Ensure the shared `MapCameraStateMachine` preserves all existing behaviors tested on iOS:
  - Queues `lastMapPosition`, `places`, and `focusedCoordinate` while awaiting map readiness/style load.
  - On style load / map readiness for `MapCameraPurpose.Main`: if `lastMapPosition != null` and neither initial restore nor place fitting has happened yet, emits `RestoreCamera(lastMapPosition)` and marks the current `places` as already fitted so the initial Places emission does not overwrite the restored camera; otherwise fits `places` if non-empty.
  - When `places` changes to a new non-empty list (after initial restore): computes `GeoBounds.paddedAround(places, percentageIncrease = 0.1)`; if `places.size == 1` or the bounds span is degenerate (`north - south < 1e-5 && east - west < 1e-5`), emits `CenterOn(places.first().location, minZoom = 15.0, animated = false)`, else emits `FitBounds(...)`.
  - When `places` becomes empty (`emptyList()`), clears `lastFittedPlaces` and emits no command (never triggering a delayed `RestoreCamera`).
  - For `MapCameraPurpose.Category`, `updateFocus(location)` emits `CenterOn(location, minZoom = 15.0, animated = true)` once per distinct coordinate.
- Update Android's `MapScreen` (`:feature:map`) and `PlaceCategoryScreen` (`:feature:place-category`) to use the shared `MapCameraStateMachine`:
  - When `MapCameraCommand.CenterOn` is emitted (including when a single `Place` is loaded or when a user taps a `Place` in `PlaceCategoryScreen`), animate the MapLibre Compose camera to `location` with `zoom = maxOf(mapState.cameraPosition.zoom, command.minZoom)`.
  - When `MapCameraCommand.FitBounds` is emitted, animate the camera to the non-degenerate `BoundingBox`.
  - When `MapCameraCommand.RestoreCamera` is emitted, animate the camera to the restored `MapCameraPosition`.
  - When the user taps the "reset to places bounding box" floating action button on `MapScreen`, use the same degenerate/single-Place guard (centering at `minZoom = 15.0` if degenerate, or fitting bounds otherwise).
- Update iOS's `MapLibreMapView` and `MapCameraStateMachineTests.swift` to use or wrap the shared `MapCameraStateMachine` from `Shared` (or test the state machine in `:core:domain/src/commonTest` on both JVM and iOS targets).

### 5. Complete ADR-0001 Shared Resource Parity on Android and Prune Dead Code (`:core:resources`, `:core:model`, `:core:common`, `:app`, `:feature:*`)

- Move all remaining Android-only user-visible strings into `:core:resources/src/commonMain/moko-resources/base/strings.xml` (reusing existing `MR.strings` keys where they already exist, such as `MR.strings.osm_attribution`, `MR.strings.camera_access_denied`, `MR.strings.enable_camera_access_message`, `MR.strings.location_access_off`, `MR.strings.enable_location_access_message`, `MR.strings.search_radius`, `MR.strings.open_in_maps`, and adding any missing keys such as `back`, `grant_camera_permission`, `location_disabled_title`, `location_disabled_message`, `open_in_google_maps`):
  - Delete `feature/places/src/main/res/values/strings.xml`, `feature/camera/src/main/res/values/strings.xml`, and `core/common/src/androidMain/res/values/strings.xml`.
  - Remove user-visible dialog and toolbar strings from `app/src/main/res/values/strings.xml`, keeping only `app_name` required by `AndroidManifest.xml`.
- Delete unused dead types:
  - Delete `LoadingState.kt` from `:core:model`.
  - Delete `LocationSettingsState.kt` and `fun checkLocationSettings(): LocationSettingsState` on `LocationProvider` from `:core:common` ( along with `AndroidLocationProvider.checkLocationSettings()`, `IosLocationProvider.checkLocationSettings()`, and stub implementations in test fakes).

### 6. Distinct iOS AR Input Observation (`iosApp`)

- Delete the single-consumer `PlacesProviding` protocol (`iosApp/Sources/Places/PlacesProviding.swift`).
- In `NearbyPlacesModel.swift`, expose distinct observable properties or only notify `ARCameraModel` when `allPlaces` or `activeLocation` actually changes (comparing `state.allPlaces != oldValue.allPlaces || state.activeLocation != oldValue.activeLocation`), or pass `(allPlaces, activeLocation)` updates directly so unrelated `PlacesUiState` emissions (such as `customLocationAddress` keystrokes, `customLocationSearchResults`, `userLocationAddress`, `lastMapPosition`, or `error`) do not fire `ARCameraModel.placesChanged()` and recompute the AR scene.

## Testing Decisions

- **What makes a good test**:
  Tests exercise observable outputs and emitted commands through each module's public interface rather than inspecting internal fields or testing shallow mock wiring.
  Shared logic is tested once in KMP `commonTest` and executed on both Android JVM (`testAndroidHostTest`) and iOS Simulator (`iosSimulatorArm64Test`).

- **Seam 1 - `PlacesCoordinator.state` (`:core:domain/src/commonTest`)**:
  - Update `PlacesCoordinatorTest` to assert exclusively against `coordinator.state.value` (`PlacesUiState`), removing all references to the 12 deleted `StateFlow` properties.
  - Add tests verifying that toggling a `PlaceCategory` on while `activeLocation == null` retains the category in `CategoryPlacesState.Loading` past the 1-second debounce and automatically fetches and transitions to `CategoryPlacesState.Loaded` as soon as `activeLocation` becomes non-null.
  - Trim `SightlineSharedTest` in `:shared/src/iosTest` to a concise iOS umbrella smoke test, deleting its four duplicate fake repository/provider classes and seven duplicate coordinator tests.
  - Prior art: `PlacesCoordinatorTest.kt` in `:core:domain/src/commonTest`.

- **Seam 2 - `ArSceneSession` (`:core:ar/src/commonTest`)**:
  - Verify `ArSceneSession.evaluate` and `selectPage` cover dynamic viewport and inset changes across frames (simulating portrait-to-landscape and split-screen resize), immutable `Orientation` emission, 45-degree pitch gating (`pitchOutOfRange`), Marker Slot pagination, and distance sorting.
  - Prior art: `ArSceneSessionTest.kt`, `MarkerSlotSessionTest.kt`, `MarkerLayoutCalculatorTest.kt` in `:core:ar/src/commonTest`.

- **Seam 3 - Data Repositories over Ktor `MockEngine` & In-Memory `DataStore` (`:core:data/src/commonTest`)**:
  - Test `PlacesNetworkRepository` and `AddressNetworkRepository` directly with a Ktor `MockEngine` feeding `PhotonApi`, verifying multi-tag fan-out, radius kilometer conversion, feature mapping, and Place ID / address deduplication.
  - Test `UserPreferencesLocalRepository` directly with `createUserPreferencesDataStore` backed by an in-memory `Storage<UserPreferences>`, verifying custom location, map camera position, search radius, user location enabled, partial-null handling, and `reset()`.
  - Prior art: `PhotonApiTest.kt`, `FeatureMapperTest.kt`, and `UserPreferencesDataStoreTest.kt`.

- **Seam 4 - Shared `MapCameraStateMachine` (`:core:domain/src/commonTest` and `iosAppTests`)**:
  - Test `MapCameraStateMachine` in `:core:domain/src/commonTest` across `Main` and `Category` purposes:
    - Queueing `lastMapPosition`, `places`, and `focusedCoordinate` before style/map load.
    - Restoring initial camera once on load and skipping the initial Places fit.
    - Emitting `CenterOn(minZoom = 15.0, animated = false)` when a single `Place` or co-located `Place`s produce degenerate bounds (`north - south < 1e-5 && east - west < 1e-5`).
    - Emitting `FitBounds` when two or more distinct `Place` coordinates are loaded.
    - Clearing all active categories (`places = emptyList()`) without emitting a delayed `RestoreCamera`.
    - Emitting `CenterOn(minZoom = 15.0, animated = true)` on `Category` focus updates and gating `canReportCameraChange` to `Main` after initial restore or fit.
  - Prior art: `MapCameraStateMachineTests.swift` in `iosApp/Tests`.

## Out of Scope

- Changing any user-facing feature set, visual theme, or navigation flow on Android or iOS.
- Replacing Android's C++ OpenGL ES blur shader (`:core:ar-native`) or iOS's Metal blur shader with a shared GPU rendering backend.
- Migrating iOS UI from SwiftUI / UIKit to Compose Multiplatform.

## Further Notes

- All new and migrated strings in `:core:resources/src/commonMain/moko-resources/base/strings.xml` must follow ADR-0001's positioned-placeholder rule (`%1$d`, `%1$s`).
- Preserving existing accessibility identifiers on iOS and Android ensures all smoke and UI tests continue to pass without selector changes.
