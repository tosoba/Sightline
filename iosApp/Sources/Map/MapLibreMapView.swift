import CoreLocation
import MapLibre
import os
import Shared
import SwiftUI

private enum MapFitPadding {
    static let standard = UIEdgeInsets(top: 64, left: 40, bottom: 120, right: 40)
}

/// One MapLibre wrapper for both the full-screen map and the Places sheet's category map.
///
/// The main purpose restores and persists the camera and fits the given places. The category purpose
/// never reports camera changes (so panning it cannot overwrite the persisted main-map camera), can
/// center on a selected place, and uses its own accessibility identifier so XCUITest can tell the two
/// maps apart.
struct MapLibreMapView: UIViewRepresentable {
    enum Purpose {
        case main
        case category
    }

    var purpose: Purpose = .main
    let places: [Place]
    let colorScheme: ColorScheme
    let showsUserLocation: Bool
    var lastMapPosition: MapCameraPosition? = nil
    var focusedCoordinate: GeoLocation? = nil
    var onCameraChanged: ((MapCameraPosition) -> Void)? = nil
    var accessibilityIdentifier = "nearby-map"
    var fitPadding = MapFitPadding.standard

    func makeCoordinator() -> Coordinator {
        Coordinator(purpose: purpose, onCameraChanged: onCameraChanged)
    }

    func makeUIView(context: Context) -> MLNMapView {
        let mapView = MLNMapView(frame: .zero)
        mapView.delegate = context.coordinator
        // Location is opt-in: assigning true starts CoreLocation and prompts for authorization.
        mapView.showsUserLocation = false
        mapView.isZoomEnabled = true
        mapView.isScrollEnabled = true
        mapView.isRotateEnabled = true
        mapView.isPitchEnabled = true
        // The app's shared location provider owns the authorization prompt; this map only shows the dot.
        mapView.shouldRequestAuthorizationToUseLocationServices = false
        mapView.accessibilityIdentifier = accessibilityIdentifier
        mapView.accessibilityLabel = MR.strings().map_places_summary.localized([
            context.coordinator.labelPrefix,
            0,
        ])

        context.coordinator.attach(mapView)
        context.coordinator.applyStyle(colorScheme, to: mapView)
        return mapView
    }

    func updateUIView(_ mapView: MLNMapView, context: Context) {
        context.coordinator.onCameraChanged = onCameraChanged
        if mapView.showsUserLocation != showsUserLocation {
            mapView.showsUserLocation = showsUserLocation
        }
        context.coordinator.applyStyle(colorScheme, to: mapView)
        context.coordinator.update(lastMapPosition: lastMapPosition)
        context.coordinator.update(focusedCoordinate: focusedCoordinate)
        context.coordinator.update(places: places, fitPadding: fitPadding)
    }

    final class Coordinator: NSObject, MLNMapViewDelegate {
        private static let log = Logger(subsystem: "com.trm.sightline", category: "map")

        let labelPrefix: String

        var onCameraChanged: ((MapCameraPosition) -> Void)?

        private weak var mapView: MLNMapView?
        private var colorScheme: ColorScheme?
        private var stateMachine: MapCameraStateMachine
        private var places: [Place] = []
        private var annotations: [MLNPointAnnotation] = []
        private var fitPadding = MapFitPadding.standard

        init(purpose: Purpose, onCameraChanged: ((MapCameraPosition) -> Void)?) {
            labelPrefix = purpose == .category
                ? MR.strings().category_map.localized
                : MR.strings().nearby_places_map.localized
            stateMachine = MapCameraStateMachine(
                purpose: purpose == .category ? MapCameraPurpose.category : MapCameraPurpose.main
            )
            self.onCameraChanged = onCameraChanged
        }

        func attach(_ mapView: MLNMapView) {
            self.mapView = mapView
        }

        func applyStyle(_ scheme: ColorScheme, to mapView: MLNMapView) {
            guard colorScheme != scheme else { return }
            colorScheme = scheme
            stateMachine.styleWillLoad()

            let name = scheme == .dark ? "dark_style" : "light_style"
            guard let styleURL = Bundle.main.url(forResource: name, withExtension: "json") else {
                assertionFailure("Missing bundled map style \(name).json")
                return
            }
            mapView.styleURL = styleURL
        }

        func update(lastMapPosition: MapCameraPosition?) {
            execute(stateMachine.updateLastMapPosition(position: lastMapPosition))
        }

        func update(focusedCoordinate: GeoLocation?) {
            execute(stateMachine.updateFocus(location: focusedCoordinate))
        }

        func update(places: [Place], fitPadding: UIEdgeInsets) {
            self.fitPadding = fitPadding
            if places != self.places {
                self.places = places
                syncAnnotations()
            }
            execute(stateMachine.updatePlaces(places: places))
        }

        func mapView(_: MLNMapView, didFinishLoading _: MLNStyle) {
            let commands = stateMachine.styleDidLoad()
            syncAnnotations()
            execute(commands)
        }

        func mapView(_ mapView: MLNMapView, regionDidChangeAnimated _: Bool) {
            guard stateMachine.canReportCameraChange, let onCameraChanged else {
                return
            }

            let position = MapCameraPosition(
                latitude: mapView.centerCoordinate.latitude,
                longitude: mapView.centerCoordinate.longitude,
                zoom: mapView.zoomLevel,
                bearing: mapView.direction,
                pitch: Double(mapView.camera.pitch)
            )
            onCameraChanged(position)
        }

        func mapView(
            _: MLNMapView,
            annotationCanShowCallout _: any MLNAnnotation
        ) -> Bool {
            true
        }

        private func execute(_ commands: [MapCameraCommand]) {
            guard let mapView, !commands.isEmpty else { return }

            for command in commands {
                switch onEnum(of: command) {
                case let .restoreCamera(restored):
                    restore(restored.position, on: mapView)
                case let .fitBounds(bounds):
                    mapView.setVisibleCoordinateBounds(
                        MLNCoordinateBoundsMake(
                            CLLocationCoordinate2D(
                                latitude: bounds.south,
                                longitude: bounds.west
                            ),
                            CLLocationCoordinate2D(
                                latitude: bounds.north,
                                longitude: bounds.east
                            )
                        ),
                        edgePadding: fitPadding,
                        animated: true,
                        completionHandler: nil
                    )
                case let .centerOn(focus):
                    // A non-animated centerOn is the single-place fallback and resets the zoom; a focus only zooms in.
                    let zoom = focus.animated
                        ? max(focus.minZoom, mapView.zoomLevel)
                        : focus.minZoom
                    mapView.setCenter(
                        CLLocationCoordinate2D(
                            latitude: focus.location.latitude,
                            longitude: focus.location.longitude
                        ),
                        zoomLevel: zoom,
                        direction: mapView.direction,
                        animated: focus.animated
                    )
                }
            }
        }

        private func restore(_ position: MapCameraPosition, on mapView: MLNMapView) {
            mapView.setCenter(
                CLLocationCoordinate2D(
                    latitude: position.latitude,
                    longitude: position.longitude
                ),
                zoomLevel: position.zoom,
                direction: position.bearing,
                animated: false
            )
            let camera = mapView.camera
            camera.pitch = CGFloat(position.pitch)
            mapView.setCamera(camera, animated: false)

            Self.log.info(
                "restored map camera \(position.latitude, privacy: .public), \(position.longitude, privacy: .public), zoom \(position.zoom, privacy: .public), bearing \(position.bearing, privacy: .public), pitch \(position.pitch, privacy: .public)"
            )
        }

        private func syncAnnotations() {
            guard let mapView, stateMachine.isStyleLoaded else { return }

            if !annotations.isEmpty {
                mapView.removeAnnotations(annotations)
            }

            annotations = places.map { place in
                let annotation = MLNPointAnnotation()
                annotation.coordinate = CLLocationCoordinate2D(
                    latitude: place.latitude,
                    longitude: place.longitude
                )
                annotation.title = place.name
                annotation.subtitle = place.category.title
                return annotation
            }

            if !annotations.isEmpty {
                mapView.addAnnotations(annotations)
            }

            let count = places.count
            mapView.accessibilityLabel = count == 1
                ? MR.strings().map_place_summary.localized([labelPrefix])
                : MR.strings().map_places_summary.localized([labelPrefix, count])
        }
    }
}
