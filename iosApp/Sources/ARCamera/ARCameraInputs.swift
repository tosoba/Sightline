import Shared

/// The only two Places inputs the AR scene reacts to.
///
/// `NearbyPlacesModel` writes this on every consolidated state emission, but equal values do not
/// notify, so unrelated changes (search text, addresses, saved camera, errors) never reach the AR
/// camera. One observer is enough because a single AR camera is presented at a time.
@MainActor
final class ARCameraInputs {
    private(set) var places: [Place] = []
    private(set) var activeLocation: GeoLocation?

    private var onChange: (() -> Void)?

    func update(places: [Place], activeLocation: GeoLocation?) {
        var changed = false
        if self.places != places {
            self.places = places
            changed = true
        }
        if self.activeLocation != activeLocation {
            self.activeLocation = activeLocation
            changed = true
        }
        if changed {
            onChange?()
        }
    }

    func setObserver(_ observer: (() -> Void)?) {
        onChange = observer
    }
}
