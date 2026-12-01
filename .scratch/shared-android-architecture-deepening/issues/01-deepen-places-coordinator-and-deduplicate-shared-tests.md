# 01: Deepen PlacesCoordinator onto a single state interface, retain pre-location Place Category selections, and deduplicate :shared test fakes

**What to build:** Shrink `PlacesCoordinator`'s public state surface to its single consolidated `state: StateFlow<PlacesUiState>` plus intent methods by removing the twelve unused fine-grained `StateFlow` properties and intermediate combine snapshots. Fix the pre-location Place Category toggle bug so toggling a Place Category on while `activeLocation` is `null` keeps the category active in `CategoryPlacesState.Loading` past the one-second debounce and automatically fetches its Places as soon as `activeLocation` resolves. Delete the unused `LocationSettingsState`, `LocationProvider.checkLocationSettings()`, and `LoadingState` types, and remove the four duplicate fake adapters and seven duplicate coordinator tests from `:shared`'s iOS test suite.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `PlacesCoordinator` exposes `val state: StateFlow<PlacesUiState>` and the public intent methods (`onTogglePlaceCategory`, `setUserLocationEnabled`, `setSearchRadius`, `setCustomLocationAddress`, `onCustomLocationSearchResultClick`, `cancelCustomLocationSearch`, `saveMapPosition`, `refreshLocationSettings`) as its sole public interface; the 12 legacy public `StateFlow` properties (`places`, `allPlaces`, `activeLocation`, `userLocation`, `userLocationAddress`, `customLocation`, `customLocationAddress`, `customLocationSearchResults`, `userLocationEnabled`, `searchRadius`, `lastMapPosition`, `error`) and intermediate snapshot classes are removed.
- [x] `PlacesCoordinator` updates `PlacesUiState` atomically so `state.value` immediately reflects synchronous intent transitions without drifting across 12 separate `MutableStateFlow` instances.
- [x] When a user toggles a `PlaceCategory` on while `activeLocation == null`, the category remains active in `CategoryPlacesState.Loading` after the 1-second debounce rather than being deleted from `activeCategories` and `places`, and automatically fetches and transitions to `CategoryPlacesState.Loaded` as soon as a non-null `activeLocation` arrives.
- [x] When `activeLocation` transitions from non-null to `null` while categories are active, active categories remain tracked and automatically refetch as soon as `activeLocation` becomes non-null again.
- [x] The unused `LoadingState` sealed interface in `:core:model` and the unused `LocationSettingsState` enum and `LocationProvider.checkLocationSettings()` method in `:core:common` (along with platform and test stub implementations) are deleted.
- [x] `PlacesCoordinatorTest` in `:core:domain` (`commonTest`) asserts exclusively against `coordinator.state.value` and includes coverage for pre-location Place Category toggling and subsequent Active Location resolution.
- [x] `SightlineSharedTest` in `:shared` (`iosTest`) is trimmed to a lightweight iOS framework smoke test, deleting the 4 duplicate fake classes (`FakePlacesRepository`, `FakeAddressRepository`, `FakeUserPreferencesRepository`, `FakeLocationProvider`) and 7 duplicate coordinator tests.

## Resolution

Implemented on `integration/shared-android-architecture-deepening`.

- `PlacesCoordinator` keeps one `MutableStateFlow<PlacesUiState>`; the twelve fine-grained flows and the three snapshot classes are gone, and intents update state atomically (`19f53f1`).
- Toggling a category before an Active Location exists keeps it `Loading` past the debounce and fetches when the location resolves; a non-null to null transition keeps active categories `Loading` and refetches on return (`19f53f1`).
- `LoadingState`, `LocationSettingsState` and `LocationProvider.checkLocationSettings()` are deleted (`651c64e`).
- `PlacesModule` provides the coordinator from the graph; `MainViewModel` and `IosAppGraph` inject it, and `SightlineShared` no longer exposes a multi-dependency constructor (`b78c186`).
- `PlacesCoordinatorTest` asserts only against `state.value` and covers both location transitions; the `:shared` iOS suite is a two-line smoke test with no fakes.
