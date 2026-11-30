# 01: Deepen AR Marker scene session in :core:ar and fix production Place altitude projection

**What to build:** Consolidate orientation tracking, 45-degree pitch-limit gating (`Orientation.pitchWithinLimit`), adaptive card layout calculation, Marker Slot session caching and page-following, 3D-to-2D projection, vertical Marker Slot alignment, viewport clipping, distance sorting, and the 3-page sliding picker window into a single stateful AR scene session module in `:core:ar`. Delete the shallow `ArProjection` pass-through wrapper, migrate the iOS AR camera model to evaluate frames through this single shared session, and gate synthetic altitude offsets strictly on synthetic mode so real OpenStreetMap Places always project at true altitude.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] A single stateful AR scene session module in `:core:ar` accepts layout configuration, viewport and usable inset dimensions, `ScreenRotation`, device `RotationMatrix` (or `Orientation`), Active Location, candidate Places, an `isObscured` flag, and page selection intents (`selectPage`), and returns an immutable frame snapshot containing current `Orientation`, `pitchOutOfRange` (from `!orientation.pitchWithinLimit`), resolved `MarkerLayoutGeometry`, `currentPage`, `totalPages`, `pageWindow` (up to 3 pages), and distance-sorted visible AR Marker placements.
- [x] Each placement combines horizontal bounds from 3D projection (`projected.isInFront && projected.isDrawn`) with vertical center from `MarkerSlot.y`, clipped to vertical viewport bounds (`maxY > 0 && minY < viewportHeight`).
- [x] When `pitchOutOfRange` or `isObscured` is true, or when Active Location / orientation is absent, the frame snapshot returns an empty placements list while preserving layout geometry and page state.
- [x] The shallow `ArProjection` wrapper class and its standalone wrapper test are removed in favor of the deepened AR scene session module.
- [x] Real OpenStreetMap Places on iOS receive zero synthetic altitude offset (`camera.altitude`), and `ARCameraSyntheticFixtures` altitude offsets (`+10 m` / `-4 m`) are applied exclusively when running in synthetic mode.
- [x] The iOS AR camera model and AR Marker Page Picker delegate frame evaluation and page window calculation to the deepened `:core:ar` scene session instead of duplicating pitch-limit checks, slot/projection loops, and `MarkerPageWindow` calls.
- [x] Comprehensive unit tests in `:core:ar` `commonTest` verify the full scene pipeline (orientation update, pitch limit gating, layout calculation, 10-meter Active Location cache reuse vs. reassignment, Screen Rotation page-following, vertical slot placement, viewport clipping, distance sorting, and zero altitude offset for live Places) on both Android JVM and iOS Simulator targets.

## Comments

2026-11-30 - Resolved on `integration/architecture-deepening`.

Added `ArSceneSession` in `:core:ar` (`scene/ArSceneSession.kt`, `ArSceneFrame.kt`, `ArSceneInput.kt`), folding orientation tracking, `pitchWithinLimit` gating, layout calculation, `MarkerSlotSession` assignment and page following, projection, vertical slot placement, viewport clipping, distance sorting and the `MarkerPageWindow`. Deleted `ArProjection` and its test. The iOS AR camera model and page picker now consume the frame snapshot. Live Places go through `ARLiveCameraFeed.scenePlaces(live:)` with a zero altitude offset; `ARCameraSyntheticFixtures` offsets apply only to `ARSyntheticCameraFeed`.

Commits: `467cd8b` (merged as `24b3774`), review fixes in `771a30c` and `4dc7fa7`.
Verification: `:core:ar` 102 tests on both Android host and iOS simulator; `ARCameraFeedTests` covers the live zero-offset and synthetic fixture-offset paths.
