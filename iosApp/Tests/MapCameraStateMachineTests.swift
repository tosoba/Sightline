import Shared
@testable import Sightline
import Testing

struct MapCameraStateMachineTests {
    private let savedCamera = MapCameraPosition(
        latitude: 50,
        longitude: 20,
        zoom: 12,
        bearing: 30,
        pitch: 45
    )

    private func place(_ id: String, latitude: Double, longitude: Double) -> Place {
        Place(
            id: id,
            name: id,
            latitude: latitude,
            longitude: longitude,
            category: .foodDrink
        )
    }

    private func location(_ latitude: Double, _ longitude: Double) -> GeoLocation {
        GeoLocation(
            latitude: latitude,
            longitude: longitude,
            altitude: 0,
            horizontalAccuracyMeters: nil,
            timestampMillis: 0
        )
    }

    @Test
    func queuesInputsUntilStyleLoadsThenRestoresCamera() {
        let a = place("a", latitude: 10, longitude: 20)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updateLastMapPosition(savedCamera).isEmpty)
        #expect(machine.updatePlaces([a]).isEmpty)
        #expect(machine.phase == .awaitingStyle)
        #expect(!machine.canReportCameraChange)

        #expect(machine.styleDidLoad() == [.restoreCamera(savedCamera)])
        #expect(
            machine.phase == .ready(
                hasRestoredInitialCamera: true,
                lastFittedPlaces: [a]
            )
        )
        #expect(machine.canReportCameraChange)
    }

    @Test
    func styleLoadWithoutSavedCameraFitsPlaces() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updatePlaces([a, b]).isEmpty)
        #expect(
            machine.styleDidLoad() == [
                .fitBounds(south: 9, west: 19, north: 31, east: 41),
            ]
        )
        #expect(
            machine.phase == .ready(
                hasRestoredInitialCamera: false,
                lastFittedPlaces: [a, b]
            )
        )
        #expect(machine.canReportCameraChange)
    }

    @Test
    func restoredCameraWithPlacesLoadedSkipsTheInitialFit() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        let c = place("c", latitude: 50, longitude: 60)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updateLastMapPosition(savedCamera).isEmpty)
        #expect(machine.updatePlaces([a, b]).isEmpty)
        #expect(machine.styleDidLoad() == [.restoreCamera(savedCamera)])
        #expect(machine.updatePlaces([a, b]).isEmpty)

        #expect(
            machine.updatePlaces([a, b, c]) == [
                .fitBounds(south: 8, west: 18, north: 52, east: 62),
            ]
        )
    }

    @Test
    func restoredCameraSkipsTheFirstPlacesLoadWhenPlacesArriveLater() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updateLastMapPosition(savedCamera).isEmpty)
        #expect(machine.styleDidLoad() == [.restoreCamera(savedCamera)])
        #expect(machine.updatePlaces([a, b]).isEmpty)
        #expect(
            machine.phase == .ready(
                hasRestoredInitialCamera: true,
                lastFittedPlaces: [a, b]
            )
        )

        #expect(
            machine.updatePlaces([a]) == [
                .centerOn(a.location, minZoom: 15, animated: false),
            ]
        )
    }

    @Test
    func singlePlaceCentersAtZoomFifteen() {
        let a = place("a", latitude: 10, longitude: 20)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updatePlaces([a]).isEmpty)
        #expect(
            machine.styleDidLoad() == [
                .centerOn(a.location, minZoom: 15, animated: false),
            ]
        )
    }

    @Test
    func coLocatedPlacesCenterAtZoomFifteen() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 10, longitude: 20)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updatePlaces([a, b]).isEmpty)
        #expect(
            machine.styleDidLoad() == [
                .centerOn(a.location, minZoom: 15, animated: false),
            ]
        )
    }

    @Test
    func placesSharingLatitudeStillFitWhenLongitudesDiffer() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 10, longitude: 40)
        var machine = MapCameraStateMachine(purpose: .main)

        #expect(machine.updatePlaces([a, b]).isEmpty)
        #expect(
            machine.styleDidLoad() == [
                .fitBounds(south: 10, west: 19, north: 10, east: 41),
            ]
        )
    }

    @Test
    func categoryFocusCentersOncePerDistinctCoordinate() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        let first = location(10, 20)
        let second = location(30, 40)
        var machine = MapCameraStateMachine(purpose: .category)

        #expect(machine.updatePlaces([a, b]).isEmpty)
        _ = machine.styleDidLoad()
        #expect(!machine.canReportCameraChange)

        #expect(
            machine.updateFocus(first) == [
                .centerOn(first, minZoom: 15, animated: true),
            ]
        )
        #expect(machine.updateFocus(first).isEmpty)
        #expect(
            machine.updateFocus(second) == [
                .centerOn(second, minZoom: 15, animated: true),
            ]
        )
    }

    @Test
    func queuedCategoryFocusAppliesOnStyleLoad() {
        let focus = location(10, 20)
        var machine = MapCameraStateMachine(purpose: .category)

        #expect(machine.updateFocus(focus).isEmpty)
        #expect(
            machine.styleDidLoad() == [
                .centerOn(focus, minZoom: 15, animated: true),
            ]
        )
    }

    @Test
    func cameraReportingRequiresMainPurposeAndAnEstablishedCamera() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)

        var unloaded = MapCameraStateMachine(purpose: .main)
        #expect(!unloaded.canReportCameraChange)

        var fitting = MapCameraStateMachine(purpose: .main)
        _ = fitting.updatePlaces([a, b])
        #expect(!fitting.canReportCameraChange)
        _ = fitting.styleDidLoad()
        #expect(fitting.canReportCameraChange)

        var restored = MapCameraStateMachine(purpose: .main)
        _ = restored.updateLastMapPosition(savedCamera)
        _ = restored.styleDidLoad()
        #expect(restored.canReportCameraChange)

        var category = MapCameraStateMachine(purpose: .category)
        _ = category.updatePlaces([a, b])
        _ = category.styleDidLoad()
        #expect(!category.canReportCameraChange)
    }

    @Test
    func clearingPlacesRefitsWhenPlacesReturn() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        var machine = MapCameraStateMachine(purpose: .main)

        _ = machine.updatePlaces([a, b])
        _ = machine.styleDidLoad()

        #expect(machine.updatePlaces([]).isEmpty)
        #expect(machine.canReportCameraChange)
        #expect(
            machine.updatePlaces([a, b]) == [
                .fitBounds(south: 9, west: 19, north: 31, east: 41),
            ]
        )
    }

    @Test
    func styleReloadKeepsTheEstablishedCameraAndFittedPlaces() {
        let a = place("a", latitude: 10, longitude: 20)
        let b = place("b", latitude: 30, longitude: 40)
        var machine = MapCameraStateMachine(purpose: .main)

        _ = machine.updateLastMapPosition(savedCamera)
        _ = machine.updatePlaces([a, b])
        #expect(machine.styleDidLoad() == [.restoreCamera(savedCamera)])

        machine.styleWillLoad()
        #expect(machine.phase == .awaitingStyle)
        #expect(machine.styleDidLoad().isEmpty)
        #expect(
            machine.phase == .ready(
                hasRestoredInitialCamera: true,
                lastFittedPlaces: [a, b]
            )
        )
    }
}
