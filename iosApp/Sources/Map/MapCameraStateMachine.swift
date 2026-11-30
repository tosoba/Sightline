import Shared

enum MapCameraPhase: Equatable {
    case awaitingStyle
    case ready(hasRestoredInitialCamera: Bool, lastFittedPlaces: [Place]?)
}

enum MapCameraCommand: Equatable {
    case restoreCamera(MapCameraPosition)
    case fitBounds(south: Double, west: Double, north: Double, east: Double)
    case centerOn(GeoLocation, minZoom: Double, animated: Bool)
}

struct MapCameraStateMachine {
    enum Purpose: Equatable {
        case main
        case category
    }

    private let purpose: Purpose
    private var styleLoaded = false
    private var hasRestoredInitialCamera = false
    private var hasFittedPlaces = false
    private var lastFittedPlaces: [Place]?
    private var currentPlaces: [Place] = []
    private var lastMapPosition: MapCameraPosition?
    private var pendingFocus: GeoLocation?
    private var lastAppliedFocus: GeoLocation?

    init(purpose: Purpose) {
        self.purpose = purpose
    }

    var phase: MapCameraPhase {
        guard styleLoaded else { return .awaitingStyle }
        return .ready(
            hasRestoredInitialCamera: hasRestoredInitialCamera,
            lastFittedPlaces: lastFittedPlaces
        )
    }

    var isStyleLoaded: Bool {
        styleLoaded
    }

    var canReportCameraChange: Bool {
        purpose == .main
            && styleLoaded
            && (hasRestoredInitialCamera || hasFittedPlaces)
    }

    mutating func styleWillLoad() {
        styleLoaded = false
    }

    mutating func styleDidLoad() -> [MapCameraCommand] {
        guard !styleLoaded else { return [] }
        styleLoaded = true

        var commands: [MapCameraCommand] = []
        if purpose == .main,
           !hasRestoredInitialCamera,
           !hasFittedPlaces,
           let lastMapPosition
        {
            commands.append(.restoreCamera(lastMapPosition))
            hasRestoredInitialCamera = true
            if !currentPlaces.isEmpty {
                markPlacesFitted(currentPlaces)
            }
        } else if !currentPlaces.isEmpty, lastFittedPlaces != currentPlaces {
            commands.append(fitCommand(for: currentPlaces))
            markPlacesFitted(currentPlaces)
        }

        commands.append(contentsOf: applyPendingFocus())
        return commands
    }

    mutating func updateLastMapPosition(_ position: MapCameraPosition?) -> [MapCameraCommand] {
        guard let position else { return [] }
        lastMapPosition = position
        guard purpose == .main,
              styleLoaded,
              !hasRestoredInitialCamera,
              !hasFittedPlaces
        else {
            return []
        }

        hasRestoredInitialCamera = true
        return [.restoreCamera(position)]
    }

    mutating func updatePlaces(_ places: [Place]) -> [MapCameraCommand] {
        guard places != currentPlaces else { return [] }
        currentPlaces = places
        guard styleLoaded else { return [] }

        guard !places.isEmpty else {
            lastFittedPlaces = nil
            return []
        }

        // A restored camera owns the first Places load, even when that load arrives after the style.
        if hasRestoredInitialCamera, !hasFittedPlaces {
            markPlacesFitted(places)
            return []
        }

        let command = fitCommand(for: places)
        markPlacesFitted(places)
        return [command]
    }

    mutating func updateFocus(_ coordinate: GeoLocation?) -> [MapCameraCommand] {
        guard let coordinate else { return [] }
        pendingFocus = coordinate
        guard styleLoaded else { return [] }
        return applyPendingFocus()
    }

    private mutating func applyPendingFocus() -> [MapCameraCommand] {
        guard let focus = pendingFocus else { return [] }
        pendingFocus = nil
        guard purpose == .category else { return [] }

        if let lastAppliedFocus,
           lastAppliedFocus.latitude == focus.latitude,
           lastAppliedFocus.longitude == focus.longitude
        {
            return []
        }

        lastAppliedFocus = focus
        return [.centerOn(focus, minZoom: 15, animated: true)]
    }

    private mutating func markPlacesFitted(_ places: [Place]) {
        hasFittedPlaces = true
        lastFittedPlaces = places
    }

    private func fitCommand(for places: [Place]) -> MapCameraCommand {
        guard let first = places.first else {
            preconditionFailure("fitCommand requires at least one place")
        }

        let bounds = GeoBounds.companion.paddedAround(
            places: places,
            percentageIncrease: 0.1
        )
        let isDegenerate = bounds.map {
            $0.north - $0.south < 1e-5 && $0.east - $0.west < 1e-5
        } ?? true

        guard places.count > 1, let bounds, !isDegenerate else {
            return .centerOn(first.location, minZoom: 15, animated: false)
        }

        return .fitBounds(
            south: bounds.south,
            west: bounds.west,
            north: bounds.north,
            east: bounds.east
        )
    }
}
