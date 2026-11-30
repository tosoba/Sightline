import Shared

/// Synthetic adapter for simulators and scripted runs: a generated texture stands in for the camera,
/// poses are scripted, and demo Places carry the altitude offsets that keep them off the horizon.
@MainActor
final class ARSyntheticCameraFeed: ARCameraFeed {
    private let options: ARCameraLaunchOptions
    private let motion = ARCameraMotion()

    var isSynthetic: Bool {
        true
    }

    private(set) var statusText = MR.strings().synthetic_feed.localized
    var simulatedUnavailability: ARCameraUnavailability? {
        options.simulatedUnavailability?.unavailability
    }

    var isCameraAvailable: Bool {
        false
    }

    var isAuthorized: Bool {
        false
    }

    var onRotationMatrix: ((RotationMatrix) -> Void)?
    var onScreenRotation: ((ScreenRotation) -> Void)?
    var onUnavailable: ((ARCameraUnavailability) -> Void)?

    init(options: ARCameraLaunchOptions) {
        self.options = options
    }

    func start(renderer: ARCameraRenderer?) {
        if let renderer {
            renderer.setSyntheticTexture(ARCameraSyntheticFeed.makeTexture(device: renderer.device))
        }
        motion.onRotationMatrix = { [weak self] matrix in
            self?.onRotationMatrix?(matrix)
        }
        motion.start(scripted: options.attitude ?? .sweep)
    }

    func stop() {
        motion.stop()
    }

    func setScreenRotation(_ rotation: ScreenRotation) {
        motion.screenRotation = rotation
    }

    func refreshOrientation() {}

    func resumeAfterSettings(renderer _: ARCameraRenderer?) {}

    func cameraLocation(live _: GeoLocation?) -> GeoLocation? {
        ARCameraSyntheticFixtures.cameraLocation
    }

    func scenePlaces(live _: [Place]) -> [ArScenePlace] {
        ARCameraSyntheticFixtures.places().map { place in
            ArScenePlace(
                place: place,
                altitudeOffsetMeters: ARCameraSyntheticFixtures.altitudeOffset(for: place)
            )
        }
    }
}
