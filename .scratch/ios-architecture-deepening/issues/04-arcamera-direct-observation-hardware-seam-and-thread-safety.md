# 04: Direct Place observation in ARCameraModel, two-adapter hardware seam, async capture stop, and thread-safe Metal renderer

**What to build:** Have the iOS AR camera model observe the places model directly on `@MainActor` and delete the circular 70-line `ARCameraInput` diffing layer from the SwiftUI camera screen. Separate live hardware capture and motion from synthetic simulator feeds behind a two-adapter seam, make camera capture shutdown asynchronous on its session queue so switching tabs never blocks the main thread, synchronize all shared state between `@MainActor` and the Metal draw loop under the renderer's lock, preserve the appearance-derived contrasting color across `freezeBlur`, and add unit tests in `iosAppTests`.

**Blocked by:** 01, 02, 03

**Status:** resolved

- [x] `ARCameraInput` and its manual `synchronize` diffing method are removed from the AR camera SwiftUI screen; `ARCameraModel` directly tracks changes to `NearbyPlacesModel`'s Places and Active Location while active, and the view only forwards viewport geometry, active lifecycle, sheet-obscured state, and appearance changes.
- [x] Live hardware (`AVCaptureSession`, `CMMotionManager`, `UIWindowScene` orientation notifications) and synthetic simulator feeds (synthetic texture, scripted `ARScriptedAttitude` poses, simulated unavailability, synthetic Places with altitude offsets) are separated behind a clean two-adapter seam injected into `ARCameraModel`.
- [x] `ARCameraCapture.stop()` stops the `AVCaptureSession` asynchronously on `sessionQueue` (`sessionQueue.async`) rather than blocking `@MainActor` with `sessionQueue.sync`.
- [x] `ARCameraRenderer` synchronizes all reads and mutations of `holeRects`, `holeFillStyle`, `frozenFrame`, contrasting color components, and `ArBlurAnimator` under `cameraLock`, snapshotting frame inputs under lock at the start of `draw(in:)`.
- [x] `ARCameraRenderer.freezeBlur(strength:)` preserves and re-applies the stored contrasting RGB color internally after resetting `ArBlurAnimator`, removing the external caller workaround in `ARCameraModel`.
- [x] Unit tests in `iosAppTests` verify `ARCameraModel` state transitions (reactive recomputation when Places or Active Location update in `NearbyPlacesModel`, pitch-out-of-range and sheet-obscured blur transitions, page selection, and unavailability handling) using the synthetic/test adapter and verify `ARCameraRenderer` contrasting-color preservation across `freezeBlur`.

## Comments

2026-11-30 - Resolved on `integration/architecture-deepening`.

Deleted `ARCameraInput` and the manual `synchronize` diffing. `ARCameraModel` observes the places model through the new `PlacesProviding` seam with a generation-guarded `withObservationTracking` loop, and hardware sits behind the `ARCameraFeed` protocol (`ARLiveCameraFeed` / `ARSyntheticCameraFeed`). `ARCameraCapture.stop()` dispatches asynchronously. Renderer state (`holeRects`, `holeFillStyle`, blur frame, contrasting colour, metrics) is snapshot once per draw under `cameraLock`; blur and colour animation moved into the Metal-free `ARCameraBlurState`, so `freezeBlur` keeps the appearance-derived tint and the caller workaround is gone.

Commits: `5b860b7` (merged as the integration tip at the time), review fixes in `0dbcd1b` (retire stale observers, deduplicate unavailability copy).
Verification: `ARCameraModelTests` (8), `ARCameraBlurStateTests` (3), `ARCameraFeedTests` (2).
