# 03: Fold :api:photon into :core:data, test real repositories over MockEngine and in-memory DataStore, and complete ADR-0001 Android resource parity

**What to build:** Fold the 3-file `:api:photon` module into `:core:data` so `PhotonApi`, `FeatureMapper`, and all GeoJSON wire models are `internal` to `:core:data`. Add comprehensive unit tests in `:core:data` (`commonTest`) exercising `PlacesNetworkRepository` and `AddressNetworkRepository` over Ktor's `MockEngine` and `UserPreferencesLocalRepository` over an in-memory `Storage<UserPreferences>` adapter. Remove the duplicate distance-formatting test file in `:core:common`, and complete ADR-0001 shared resource migration on Android by moving all remaining user-visible strings from local `strings.xml` files into `:core:resources` (`MR.strings`).

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `PhotonApi`, `PhotonApiModule`, and `GeoJson` move into `:core:data` (`commonMain`), the standalone `:api:photon` Gradle module is removed from `settings.gradle.kts` and build dependencies, and `PhotonApi`, `FeatureMapper`, `FeatureCollection`, `Feature`, `Geometry`, and `FeatureProperties` are marked `internal` to `:core:data`.
- [x] Unit tests in `:core:data` (`commonTest`) test `PlacesNetworkRepository` and `AddressNetworkRepository` directly over Ktor's `MockEngine`, verifying multi-tag fan-out for a `PlaceCategory`, meter-to-kilometer radius conversion, GeoJSON feature mapping, `Place.id` deduplication across tag queries, reverse-geocoded address extraction, and `CustomLocation.address` deduplication.
- [x] Unit tests in `:core:data` (`commonTest`) test `UserPreferencesLocalRepository` directly over `createUserPreferencesDataStore` with an in-memory `Storage<UserPreferences>`, verifying custom location persistence and partial-null handling, map camera position persistence and partial-null handling, search radius default (`OneKilometer`) and updates, user location enabled flag updates, and `reset()`.
- [x] Duplicate distance-formatting tests in `:core:common` (`DistanceFormattingTest.kt` vs `NumberExtensionsTest.kt`) are consolidated into a single test file.
- [x] All remaining user-visible strings in Android's `feature/places/src/main/res/values/strings.xml`, `feature/camera/src/main/res/values/strings.xml`, `core/common/src/androidMain/res/values/strings.xml`, and `app/src/main/res/values/strings.xml` (except `app_name` required by `AndroidManifest.xml`) are migrated to `:core:resources` (`MR.strings`) per ADR-0001, and the three redundant module `strings.xml` files are deleted.

## Resolution

Implemented on `integration/shared-android-architecture-deepening` (`20c4441`, `0f484e6`, `58c736f`, merged in `5d3e3ef`).

- `PhotonApi`, `GeoJson` and `FeatureMapper` are internal to `:core:data`; `:api:photon` is removed from `settings.gradle.kts`, the build and `kmpHostTestProjects`.
- `PhotonApiModule` was deleted rather than moved: a public Metro binding cannot return an internal type, so both repositories take an `HttpClient` and build the client internally. The graph still resolves and the app compiles.
- `PlacesNetworkRepository` and `AddressNetworkRepository` are tested over Ktor `MockEngine`; `UserPreferencesLocalRepository` is tested over an in-memory `Storage<UserPreferences>`. OSM tag fan-out, radius conversion, feature mapping, id/address deduplication and partial-null preferences are covered.
- The duplicate distance-formatting suite was merged into `NumberExtensionsTest`.
- All remaining user-visible copy moved to `:core:resources` with the OSM attribution unified, and the three module `strings.xml` files are deleted; only `app_name` remains local.
