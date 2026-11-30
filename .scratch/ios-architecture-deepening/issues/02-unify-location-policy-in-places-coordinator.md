# 02: Unify User Location authorization and service availability inside PlacesCoordinator and collapse NearbyPlacesModel

**What to build:** Absorb location authorization and system location-services observation into `PlacesCoordinator` and `PlacesUiState` so the domain coordinator is the sole owner of User Location availability rules. Whenever location authorization becomes denied or restricted, or system location services are off while `userLocationEnabled` is true, `PlacesCoordinator` automatically disables and persists `userLocationEnabled = false`. Remove the raw location flows from the iOS umbrella facade, collapse the sixteen mirrored properties and parallel tasks in the iOS places model into a single `PlacesUiState` observation loop, remove duplicate denial checks and duplicate search-text state from the Places & Location sheet, and expose a test-accessible initializer on the iOS shared facade.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `PlacesUiState` includes `authorization: LocationAuthorization`, `isLocationServicesEnabled: Boolean`, and a computed `isLocationDenied: Boolean` property (`authorization == Denied || authorization == Restricted`).
- [x] `PlacesCoordinator` observes `locationProvider.authorizationState` and `locationProvider.isLocationEnabled()`, updates `PlacesUiState`, and automatically sets and persists `userLocationEnabled = false` whenever authorization is denied/restricted or location services are disabled while `userLocationEnabled` is true.
- [x] `PlacesCoordinator.refreshLocationSettings()` re-evaluates `locationProvider.isLocationEnabled()` and updates `PlacesUiState.isLocationServicesEnabled` without requiring external flows.
- [x] The leaky `authorizationState` and `locationEnabled` properties are removed from `SightlineShared`, and `SightlineShared` exposes a test-accessible constructor or factory accepting custom repository and location provider adapters.
- [x] The iOS places model (`NearbyPlacesModel`) observes `coordinator.state` in a single asynchronous loop, stores `PlacesUiState` as its single source of truth (without 16 separately mirrored stored properties, `observeAuthorization()`, or unstructured `locationEnabledTask` spawning), and starts from a single `.task` in the main screen.
- [x] The Places & Location sheet removes its duplicate `onAppear` authorization denial auto-disable check and binds its Custom Location search `TextField` directly to the model's `customLocationAddress` and `setCustomLocationAddress` intent without maintaining a separate synchronized `@State` search string.
- [x] Unit tests in `:core:domain` `commonTest` and `:shared` `iosTest` verify authorization state propagation, automatic `userLocationEnabled` shutoff on denial/restriction, and `refreshLocationSettings()` updates.

## Comments

2026-11-30 - Resolved on `integration/architecture-deepening`.

`PlacesUiState` gained `authorization`, `isLocationServicesEnabled` and `isLocationDenied`. `PlacesCoordinator` observes `authorizationState` and `isLocationEnabled()`, enforces the auto-disable invariant and re-reads availability in `refreshLocationSettings()`. `SightlineShared` lost the raw flows and its constructor is public. `NearbyPlacesModel` is now a single `state: PlacesUiState` plus computed accessors and one `observe()` loop; `PlacesSheet` dropped its duplicate denial check and mirrored search text.

Commits: `2bffb1c`, `751fabd`, `bdb5bc9` (merged as `71b5da9`), review fix in `8cae810`.
Verification: `:core:domain` 38 tests, `:shared` iOS simulator 9 tests, including authorization propagation, Denied/Restricted auto-shutoff and `refreshLocationSettings()` re-read.
