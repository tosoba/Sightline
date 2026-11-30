import Shared

/// Live adapter: the capture session feeds the renderer, Core Motion drives orientation, and the
/// window scene observer keeps Screen Rotation aligned with the interface.
@MainActor
final class ARLiveCameraFeed: ARCameraFeed {
    private let options: ARCameraLaunchOptions
    private let capture = ARCameraCapture()
    private let motion = ARCameraMotion()
    private let orientationObserver = ARWindowOrientationObserver()

    var isSynthetic: Bool {
        false
    }

    private(set) var statusText = MR.strings().live_camera.localized
    var simulatedUnavailability: ARCameraUnavailability? {
        options.simulatedUnavailability?.unavailability
    }

    var isCameraAvailable: Bool {
        ARCameraCapture.isCameraAvailable
    }

    var isAuthorized: Bool {
        ARCameraCapture.isAuthorized
    }

    var onRotationMatrix: ((RotationMatrix) -> Void)?
    var onScreenRotation: ((ScreenRotation) -> Void)?
    var onUnavailable: ((ARCameraUnavailability) -> Void)?

    init(options: ARCameraLaunchOptions) {
        self.options = options
    }

    func start(renderer: ARCameraRenderer?) {
        if let renderer {
            capture.onUnavailable = { [weak self] failure in
                self?.onUnavailable?(failure)
            }
            capture.start(renderer: renderer)
        }
        motion.onRotationMatrix = { [weak self] matrix in
            self?.onRotationMatrix?(matrix)
        }
        motion.start(scripted: options.attitude)
        orientationObserver.onRotationChange = { [weak self] rotation in
            self?.onScreenRotation?(rotation)
        }
        orientationObserver.start()
    }

    func stop() {
        motion.stop()
        capture.stop()
        orientationObserver.stop()
    }

    func setScreenRotation(_ rotation: ScreenRotation) {
        capture.setVideoRotationAngle(ARWindowOrientationObserver.videoRotationAngle(for: rotation))
        motion.screenRotation = rotation
    }

    func refreshOrientation() {
        orientationObserver.refresh()
    }

    func resumeAfterSettings(renderer: ARCameraRenderer?) {
        guard let renderer, isAuthorized else { return }
        capture.start(renderer: renderer)
        statusText = MR.strings().live_camera.localized
    }

    func cameraLocation(live: GeoLocation?) -> GeoLocation? {
        live
    }

    func scenePlaces(live: [Place]) -> [ArScenePlace] {
        live.map { ArScenePlace(place: $0, altitudeOffsetMeters: 0) }
    }
}
