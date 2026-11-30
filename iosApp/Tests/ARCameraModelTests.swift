import Foundation
import Observation
import Shared
@testable import Sightline
import Testing

@MainActor
@Observable
private final class FakePlaces: PlacesProviding {
    var allPlaces: [Place]
    var activeLocation: GeoLocation?

    init(allPlaces: [Place], activeLocation: GeoLocation?) {
        self.allPlaces = allPlaces
        self.activeLocation = activeLocation
    }
}

@MainActor
private final class FakeCameraFeed: ARCameraFeed {
    var isSynthetic = false
    var statusText = "Live camera"
    var simulatedUnavailability: ARCameraUnavailability?
    var isCameraAvailable = false
    var isAuthorized = false

    var onRotationMatrix: ((RotationMatrix) -> Void)?
    var onScreenRotation: ((ScreenRotation) -> Void)?
    var onUnavailable: ((ARCameraUnavailability) -> Void)?

    private(set) var isStarted = false
    private(set) var isStopped = false
    private(set) var appliedScreenRotation: ScreenRotation?

    func start(renderer _: ARCameraRenderer?) {
        isStarted = true
    }

    func stop() {
        isStopped = true
    }

    func setScreenRotation(_ rotation: ScreenRotation) {
        appliedScreenRotation = rotation
    }

    func refreshOrientation() {}

    func resumeAfterSettings(renderer _: ARCameraRenderer?) {}

    func scenePlaces(live: [Place]) -> [ArScenePlace] {
        live.map { ArScenePlace(place: $0, altitudeOffsetMeters: 0) }
    }

    func cameraLocation(live: GeoLocation?) -> GeoLocation? {
        live
    }

    func deliver(_ matrix: RotationMatrix) {
        onRotationMatrix?(matrix)
    }
}

@MainActor
struct ARCameraModelTests {
    private let origin = GeoLocation(
        latitude: 50,
        longitude: 20,
        altitude: 0,
        horizontalAccuracyMeters: nil,
        timestampMillis: 0
    )

    private let viewport = CGSize(width: 390, height: 844)

    private func place(_ id: String, metersNorth: Double, metersEast: Double = 0) -> Place {
        Place(
            id: id,
            name: id,
            latitude: origin.latitude + metersNorth / 111_111,
            longitude: origin.longitude + metersEast / 111_111,
            category: .foodDrink
        )
    }

    private func location(latitude: Double, longitude: Double) -> GeoLocation {
        GeoLocation(
            latitude: latitude,
            longitude: longitude,
            altitude: 0,
            horizontalAccuracyMeters: nil,
            timestampMillis: 0
        )
    }

    /// Camera pointing north, upright: pitch 0, azimuth 0.
    private var uprightNorth: RotationMatrix {
        RotationMatrix(
            m11: 0, m12: -1, m13: 0,
            m21: 0, m22: 0, m23: 1,
            m31: -1, m32: 0, m33: 0
        )
    }

    /// Camera tipped about 57 degrees down: beyond the shared 45 degree limit.
    private var tiltedDown: RotationMatrix {
        let pitch = 1.0
        return RotationMatrix(
            m11: 0, m12: -1, m13: 0,
            m21: 0, m22: 0, m23: 1,
            m31: -cos(pitch), m32: 0, m33: sin(pitch)
        )
    }

    private func start(
        _ model: ARCameraModel,
        feed: FakeCameraFeed,
        matrix: RotationMatrix? = nil
    ) {
        model.updateViewport(viewport, displayScale: 3)
        model.setActive(true)
        feed.deliver(matrix ?? uprightNorth)
    }

    private func settle(_ condition: @MainActor () -> Bool) async {
        for _ in 0 ..< 100 {
            if condition() {
                return
            }
            try? await Task.sleep(for: .milliseconds(2))
        }
    }

    @Test
    func recomputesWhenPlacesChange() async {
        let places = FakePlaces(allPlaces: [], activeLocation: origin)
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(model.placements.isEmpty)

        places.allPlaces = [place("a", metersNorth: 100)]
        await settle { model.placements.count == 1 }
        #expect(model.placements.map(\.id) == ["a"])

        places.allPlaces = []
        await settle { model.placements.isEmpty }
        #expect(model.placements.isEmpty)
    }

    @Test
    func recomputesWhenActiveLocationChanges() async {
        let places = FakePlaces(
            allPlaces: [place("a", metersNorth: 100)],
            activeLocation: origin
        )
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        await settle { model.placements.count == 1 }
        #expect(model.placements.count == 1)

        // Moving past the Place puts it behind the camera, so nothing is placed.
        places.activeLocation = location(latitude: origin.latitude + 0.002, longitude: origin.longitude)
        await settle { model.placements.isEmpty }
        #expect(model.placements.isEmpty)
    }

    @Test
    func pitchOutOfRangeBlursAndHidesPlacements() {
        let places = FakePlaces(
            allPlaces: [place("a", metersNorth: 100)],
            activeLocation: origin
        )
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(!model.pitchOutOfRange)
        #expect(!model.blurEnabled)
        #expect(model.placements.count == 1)

        feed.deliver(tiltedDown)
        #expect(model.pitchOutOfRange)
        #expect(model.blurEnabled)
        #expect(model.placements.isEmpty)

        feed.deliver(uprightNorth)
        #expect(!model.pitchOutOfRange)
        #expect(!model.blurEnabled)
        #expect(model.placements.count == 1)
    }

    @Test
    func sheetObscuringCameraBlursAndHidesPlacements() {
        let places = FakePlaces(
            allPlaces: [place("a", metersNorth: 100)],
            activeLocation: origin
        )
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(model.placements.count == 1)
        #expect(!model.blurEnabled)

        model.sheetObscuresCamera = true
        #expect(model.blurEnabled)
        #expect(model.placements.isEmpty)

        model.sheetObscuresCamera = false
        #expect(!model.blurEnabled)
        #expect(model.placements.count == 1)
    }

    @Test
    func selectingAPageMovesToThatPage() {
        let crowded = (0 ..< 9).map { index in
            place("p\(index)", metersNorth: 100 + Double(index), metersEast: Double(index - 4) * 5)
        }
        let places = FakePlaces(allPlaces: crowded, activeLocation: origin)
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(model.totalPages > 1)
        #expect(model.currentPage == 0)
        #expect(model.pageWindow.count <= 3)

        model.selectPage(1)
        #expect(model.currentPage == 1)
        #expect(model.placements.allSatisfy { $0.id != "p0" })

        model.selectPage(0)
        #expect(model.currentPage == 0)
    }

    @Test
    func simulatedPermissionDenialReportsUnavailability() {
        let places = FakePlaces(
            allPlaces: [place("a", metersNorth: 100)],
            activeLocation: origin
        )
        let feed = FakeCameraFeed()
        feed.simulatedUnavailability = .permissionDenied
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(model.unavailability == .permissionDenied)
        #expect(model.statusText == "Camera access denied")
        #expect(!model.isSynthetic)
    }

    @Test
    func simulatedConfigurationFailureReportsUnavailability() {
        let places = FakePlaces(allPlaces: [], activeLocation: origin)
        let feed = FakeCameraFeed()
        feed.simulatedUnavailability = .configurationFailed("boom")
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(model.unavailability == .configurationFailed("boom"))
        #expect(model.statusText == "Camera unavailable")
    }

    @Test
    func stoppingReleasesTheFeed() {
        let places = FakePlaces(allPlaces: [], activeLocation: origin)
        let feed = FakeCameraFeed()
        let model = ARCameraModel(nearby: places, options: ARCameraLaunchOptions(arguments: []), feed: feed, renderer: nil)

        start(model, feed: feed)
        #expect(feed.isStarted)

        model.setActive(false)
        #expect(feed.isStopped)
        #expect(!model.isRunning)
    }
}
