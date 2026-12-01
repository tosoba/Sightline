# 02: Drive Android AR rendering from the shared ArSceneSession and make Orientation immutable

**What to build:** Unify Android's AR Marker projection, layout calculation, Marker Slot pagination, and orientation tracking with iOS by driving Android's `ARView` and `ARMarkerRenderer` from the shared `ArSceneSession` in `:core:ar`. Make `Orientation` an immutable `data class` (`val pitch`, `val roll`, `val azimuth`), remove dead compass-mode and touch hit-testing code on Android, and dynamically compute adaptive AR Marker layout geometry from the current viewport and window insets on every frame so rotating or resizing the Android window recalculates card dimensions and row counts properly.

**Blocked by:** None (can start immediately)

**Status:** resolved

- [x] `Orientation` in `:core:ar` (`commonMain`) is an immutable `data class` with `val pitch: Float`, `val roll: Float`, and `val azimuth: Float`.
- [x] Android's `OrientationManager` emits immutable `Orientation` instances (or feeds rotation matrices directly) without mutating a shared `Orientation` reference in place, and the dead `Mode.COMPASS` branch and `axisMode` property are removed.
- [x] Android's `ARView` and `ARMarkerRenderer` delegate frame evaluation and page selection to `ArSceneSession` (`evaluate(ArSceneInput)` and `selectPage(page)`), dynamically computing `usableWidth`, `usableHeight`, and `topInset` from the live viewport and window insets instead of freezing `MarkerLayoutGeometry` at construction time.
- [x] `ARMarkerRenderer` renders `ArSceneFrame.placements` (`ArScenePlacement`) on the Android `Canvas`, clips cards to the region left of the side sheet in compact-height mode, and emits the drawn `RoundedRectF` list and pagination state (`currentPage`, `totalPages`) directly from the evaluated `ArSceneFrame`.
- [x] Android's `onSaveInstanceState` / `onRestoreInstanceState` preserves visible Place IDs for Marker Slot page-following across configuration changes, and Android's max-range distance filtering is preserved.
- [x] Dead code in `:core:ar` (`androidMain`) is removed: `ARView.onMarkerPressed`, `ARView.findNearestMarker`, `MarkersPagingState` (eliminating the off-by-one `maxPage = totalPages - 1` conversion in favor of `totalPages`), and mutable screen/distance fields on `ARMarker`.
- [x] Unit tests in `:core:ar` (`commonTest`) verify `ArSceneSession` dynamic viewport resizing across frames alongside orientation, pitch gating, Marker Slot pagination, and distance sorting on both Android JVM and iOS Simulator targets.

## Resolution

Implemented on `integration/shared-android-architecture-deepening` (`105a688`, merged in `7d91064`).

- `Orientation` is immutable; `OrientationManager` emits a fresh value per sensor event with the AR axis mapping hard-coded, and the compass mode is gone.
- `ARView` builds `ArSceneInput` from the live canvas and window insets every frame and drives `ArSceneSession.evaluate`; `ARMarkerRenderer` renders `ArSceneFrame.placements`, clips left of the side sheet in compact height, and publishes the frame plus drawn rects.
- A visible-id seam (`ArSceneInput.previouslyVisibleIds`) preserves page following across configuration changes; `ARMarker`, `MarkersPagingState`, hit-testing and the compass branch are deleted.
- `MainPager` uses `currentPage`/`totalPages` from the frame, so the off-by-one `maxPage` conversion is gone.
- The review pass made the range cap real (`DEFAULT_MAX_RANGE_METERS * RANGE_MARGIN_MULTIPLIER`) and restored the old early return when the scene is obscured.
