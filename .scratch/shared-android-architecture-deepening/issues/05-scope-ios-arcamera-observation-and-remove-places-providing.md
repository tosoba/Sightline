# 05: Scope iOS ARCameraModel observation to distinct (allPlaces, activeLocation) changes and remove PlacesProviding

**What to build:** Prevent unrelated `PlacesUiState` emissions (such as Custom Location search keystrokes, address search results, reverse-geocoded User Location address updates, Map camera saves, or transient error banners) from triggering `ARCameraModel` to recompute the AR scene on iOS. Remove the single-consumer `PlacesProviding` protocol and the manual recursive `withObservationTracking` / `observationGeneration` loop in `ARCameraModel`.

**Blocked by:** 01: Deepen PlacesCoordinator onto a single state interface, retain pre-location Place Category selections, and deduplicate :shared test fakes, 04: Share MapCameraStateMachine in KMP and fix Android single-Place zero-area bounds and initial-restore camera snap

**Status:** resolved

- [x] `ARCameraModel` only recomputes the AR scene when `allPlaces` or `activeLocation` actually changes, ignoring `PlacesUiState` emissions that only mutate `customLocationAddress`, `customLocationSearchResults`, `userLocationAddress`, `lastMapPosition`, `error`, or other non-AR fields.
- [x] The single-consumer `PlacesProviding` protocol file is deleted, and `ARCameraModel` observes distinct `(allPlaces, activeLocation)` updates without a recursive `withObservationTracking` + `observationGeneration` re-arming loop.
- [x] Unit tests in `iosAppTests` (`ARCameraModelTests`) verify that `ARCameraModel` recomputes placements when `allPlaces` or `activeLocation` changes and does not recompute when unrelated `PlacesUiState` fields change.

## Resolution

Implemented on `integration/shared-android-architecture-deepening` (`f526a37`, merged in `7152b22`).

- `NearbyPlacesModel` republishes only `allPlaces` and `activeLocation` through `ARCameraInputs`, which notifies only when one of those values changes.
- `ARCameraModel` subscribes to that input once per `start()` and drops the subscription on `stop()`; the recursive `withObservationTracking` and `observationGeneration` loop is gone.
- The single-consumer `PlacesProviding` protocol is deleted; the AR camera screen passes the model's inputs directly.
- `ARCameraModelTests` cover recomputation on Places and Active Location changes and prove that equal AR inputs (what unrelated `PlacesUiState` emissions produce) do not recompute.
