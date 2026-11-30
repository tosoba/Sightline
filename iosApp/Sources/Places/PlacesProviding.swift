import Shared

/// The narrow slice of the shared places model the AR camera observes. `NearbyPlacesModel` is
/// `@Observable`, so reading these through the protocol still registers with its observation
/// registrar.
@MainActor
protocol PlacesProviding: AnyObject {
    var allPlaces: [Place] { get }
    var activeLocation: GeoLocation? { get }
}
