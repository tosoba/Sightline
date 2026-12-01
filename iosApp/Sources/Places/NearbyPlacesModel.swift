import Foundation
import Observation
import Shared

/// Thin `@MainActor @Observable` adapter over the shared `PlacesCoordinator`.
///
/// The coordinator owns every piece of places, location, and custom-location-search state; this
/// type exposes that consolidated snapshot to SwiftUI and forwards user intents.
@MainActor
@Observable
final class NearbyPlacesModel {
    private let coordinator: PlacesCoordinator

    private(set) var state: PlacesUiState

    let arInputs = ARCameraInputs()

    var activeLocation: GeoLocation? {
        state.activeLocation
    }

    var userLocation: GeoLocation? {
        state.userLocation
    }

    var allPlaces: [Place] {
        state.allPlaces
    }

    var userLocationAddress: any LocationAddressState {
        state.userLocationAddress
    }

    var customLocationAddress: String {
        state.customLocationAddress
    }

    var customLocationSearchResults: any CustomLocationSearchState {
        state.customLocationSearchResults
    }

    var userLocationEnabled: Bool {
        state.userLocationEnabled
    }

    var searchRadius: PlaceSearchRadius {
        state.searchRadius
    }

    var lastMapPosition: MapCameraPosition? {
        state.lastMapPosition
    }

    var errorMessage: String? {
        state.error?.localizedMessage
    }

    var authorization: LocationAuthorization {
        state.authorization
    }

    var isLocationServicesDisabled: Bool {
        !state.isLocationServicesEnabled
    }

    var isLocationDenied: Bool {
        state.isLocationDenied
    }

    var hasLocation: Bool {
        state.activeLocation != nil
    }

    var isLoading: Bool {
        state.places.keys.contains(where: isLoading)
    }

    var activeCategories: [PlaceCategory] {
        PlaceCategory.allCases.filter { state.places[$0] != nil }
    }

    init(shared: SightlineShared) {
        let coordinator = shared.placesCoordinator
        self.coordinator = coordinator
        state = coordinator.state.value
    }

    func isActive(_ category: PlaceCategory) -> Bool {
        state.places[category] != nil
    }

    func isLoading(_ category: PlaceCategory) -> Bool {
        guard let categoryState = state.places[category] else { return false }
        if case .loading = onEnum(of: categoryState) {
            return true
        }
        return false
    }

    func isLoaded(_ category: PlaceCategory) -> Bool {
        guard let categoryState = state.places[category] else { return false }
        if case .loaded = onEnum(of: categoryState) {
            return true
        }
        return false
    }

    func places(in category: PlaceCategory) -> [Place] {
        guard let categoryState = state.places[category] else { return [] }
        if case let .loaded(loaded) = onEnum(of: categoryState) {
            return loaded.places
        }
        return []
    }

    // MARK: - Intents

    func onTogglePlaceCategory(_ category: PlaceCategory) {
        coordinator.onTogglePlaceCategory(category: category)
    }

    func setCustomLocationAddress(_ query: String) {
        coordinator.setCustomLocationAddress(query: query)
    }

    func onCustomLocationSearchResultClick(_ location: CustomLocation) {
        coordinator.onCustomLocationSearchResultClick(location: location)
    }

    func cancelCustomLocationSearch() {
        coordinator.cancelCustomLocationSearch()
    }

    func setUserLocationEnabled(_ enabled: Bool) {
        coordinator.setUserLocationEnabled(enabled: enabled)
    }

    func setSearchRadius(_ radius: PlaceSearchRadius) {
        guard radius != searchRadius else { return }
        coordinator.setSearchRadius(radius: radius)
    }

    func saveMapPosition(_ position: MapCameraPosition) {
        coordinator.saveMapPosition(position: position)
    }

    // MARK: - Observation

    func observe() async {
        for await state in coordinator.state {
            self.state = state
            arInputs.update(places: state.allPlaces, activeLocation: state.activeLocation)
        }
    }

    /// `CLLocationManager.locationServicesEnabled()` has no change notification, so the coordinator
    /// re-collects it on request. Call this when the app returns to the foreground.
    func refreshLocationSettings() {
        coordinator.refreshLocationSettings()
    }
}
