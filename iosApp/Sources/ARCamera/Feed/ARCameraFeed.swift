import Shared

/// The camera and motion source behind `ARCameraModel`. Implementations own either the live
/// hardware (capture session, Core Motion, orientation notifications) or the synthetic simulator
/// feed; the model only sees this seam.
@MainActor
protocol ARCameraFeed: AnyObject {
    var isSynthetic: Bool { get }
    var statusText: String { get }
    var simulatedUnavailability: ARCameraUnavailability? { get }
    var isCameraAvailable: Bool { get }
    var isAuthorized: Bool { get }

    var onRotationMatrix: ((RotationMatrix) -> Void)? { get set }
    var onScreenRotation: ((ScreenRotation) -> Void)? { get set }
    var onUnavailable: ((ARCameraUnavailability) -> Void)? { get set }

    func start(renderer: ARCameraRenderer?)
    func stop()
    func setScreenRotation(_ rotation: ScreenRotation)
    func refreshOrientation()
    func resumeAfterSettings(renderer: ARCameraRenderer?)
    func cameraLocation(live: GeoLocation?) -> GeoLocation?
    func scenePlaces(live: [Place]) -> [ArScenePlace]
}

@MainActor
enum ARCameraFeedFactory {
    static func make(options: ARCameraLaunchOptions) -> any ARCameraFeed {
        let useSynthetic = options.forceSynthetic || !ARCameraCapture.isCameraAvailable
        return useSynthetic
            ? ARSyntheticCameraFeed(options: options)
            : ARLiveCameraFeed(options: options)
    }
}

extension ARSimulatedUnavailability {
    var unavailability: ARCameraUnavailability {
        switch self {
        case .permission: .permissionDenied
        case .configuration: .configurationFailed(
                MR.strings().camera_session_unavailable.localized
            )
        }
    }
}
