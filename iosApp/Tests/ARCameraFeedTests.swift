import Shared
import Testing
@testable import Sightline

@MainActor
@Suite
struct ARCameraFeedTests {
    @Test
    func liveFeedProjectsPlacesAtTrueAltitude() {
        let feed = ARLiveCameraFeed(options: ARCameraLaunchOptions(arguments: []))
        let places = ARCameraSyntheticFixtures.places()

        let scenePlaces = feed.scenePlaces(live: places)

        #expect(scenePlaces.count == places.count)
        #expect(scenePlaces.map(\.place.id) == places.map(\.id))
        #expect(scenePlaces.allSatisfy { $0.altitudeOffsetMeters == 0 })
    }

    @Test
    func syntheticFeedAppliesFixtureAltitudeOffsets() {
        let feed = ARSyntheticCameraFeed(options: ARCameraLaunchOptions(arguments: []))
        let fixtures = ARCameraSyntheticFixtures.places()

        let scenePlaces = feed.scenePlaces(live: [])

        #expect(scenePlaces.map(\.place.id) == fixtures.map(\.id))
        #expect(scenePlaces.map(\.altitudeOffsetMeters) == [10, -4])
    }
}
