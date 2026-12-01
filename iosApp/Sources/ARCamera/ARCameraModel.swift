import CoreGraphics
import Foundation
import Metal
import Observation
import os
import Shared
import SwiftUI

/// One marker as laid out by the overlay: the card rect is also the stencil hole the renderer punches.
struct ARPlacement: Identifiable, Equatable {
    let id: String
    let name: String
    let category: PlaceCategory
    let distanceMeters: Float
    let rect: CGRect
    let cornerRadius: CGFloat
}

/// States the AR camera screen: owns the Metal renderer and the camera/motion feed, observes the
/// shared places model directly, and drives the overlay layout. Main-thread confined, matching the
/// shared scene session's scratch-state contract.
@MainActor
@Observable
final class ARCameraModel {
    private static let log = Logger(subsystem: "com.trm.sightline", category: "arcamera")

    let renderer: ARCameraRenderer?
    let options: ARCameraLaunchOptions

    private let nearby: any PlacesProviding
    private let feed: any ARCameraFeed
    private let scene: ArSceneSession

    private(set) var placements: [ARPlacement] = []
    private(set) var statusText = ""
    private(set) var orientationText = "-"
    private(set) var isSynthetic = false
    private(set) var isRunning = false
    private(set) var pitchOutOfRange = false
    private(set) var markerCount = 0
    private(set) var layoutDebugText = "-"
    private(set) var unavailability: ARCameraUnavailability?
    private(set) var errorMessage: String?

    private(set) var blurEnabled = false
    private(set) var debugBlurForced = false
    private(set) var screenRotation: ScreenRotation = .rotation0
    private(set) var currentPage = 0
    private(set) var totalPages = 1
    private(set) var pageWindow: [Int] = []

    /// Set by the Places & Location sheet owner whenever the sheet obscures the camera viewport.
    var sheetObscuresCamera = false {
        didSet {
            guard sheetObscuresCamera != oldValue else { return }
            recompute()
        }
    }

    private var viewport: CGSize = .zero
    private var safeAreaInsets = EdgeInsets()
    private var overlayOrigin: CGPoint = .zero
    private var displayScale: CGFloat = 3
    private var cameraLocation: GeoLocation?
    private var lastHoleRects: [ARHoleRect] = []
    private var observationGeneration = 0

    private static let layoutConfig = MarkerLayoutConfig(
        minMarkerHeight: 72,
        maxMarkerHeight: 88,
        minMarkerWidth: 150,
        maxMarkerWidth: 220,
        targetMarkerWidth: 160,
        minWidthDivisor: 2,
        maxWidthDivisor: 6,
        minRows: 1,
        maxRows: 6,
        verticalSpacing: 16,
        overlapGuardFraction: 0.5,
        topPadding: 12,
        sizingMode: .targetHeightFirst,
        targetRows: 6
    )
    private static let cornerRadius: CGFloat = 16

    init(
        nearby: any PlacesProviding,
        options: ARCameraLaunchOptions,
        feed: any ARCameraFeed,
        renderer: ARCameraRenderer?
    ) {
        self.nearby = nearby
        self.options = options
        self.feed = feed
        self.renderer = renderer
        scene = ArSceneSession(
            layoutConfig: Self.layoutConfig,
            cornerRadiusPx: Float(Self.cornerRadius),
            maxVisiblePages: 3
        )
        blurEnabled = resolvedBlur
    }

    static func makeDefault(
        nearby: any PlacesProviding,
        options: ARCameraLaunchOptions = .current
    ) -> ARCameraModel {
        let renderer = MTLCreateSystemDefaultDevice().flatMap { device in
            ARCameraRenderer(
                device: device,
                colorPixelFormat: .bgra8Unorm,
                stencilPixelFormat: .stencil8
            )
        }
        let model = ARCameraModel(
            nearby: nearby,
            options: options,
            feed: ARCameraFeedFactory.make(options: options),
            renderer: renderer
        )
        if renderer == nil {
            model.errorMessage = MR.strings().metal_unavailable.localized
        }
        return model
    }

    // MARK: - Lifecycle

    func setActive(_ active: Bool) {
        guard active != isRunning else { return }
        if active {
            start()
        } else {
            stop()
        }
    }

    private func start() {
        isRunning = true
        unavailability = nil
        renderer?.holeFillStyle = options.holeFill

        feed.onRotationMatrix = { [weak self] matrix in
            self?.apply(matrix)
        }
        feed.onScreenRotation = { [weak self] rotation in
            self?.applyScreenRotation(rotation)
        }
        feed.onUnavailable = { [weak self] failure in
            self?.handle(failure)
        }
        feed.start(renderer: renderer)
        isSynthetic = feed.isSynthetic
        cameraLocation = feed.cameraLocation(live: nearby.activeLocation)
        statusText = feed.statusText
        Self.log.info(
            "start: \(self.isSynthetic ? "synthetic" : "live", privacy: .public) feed, camera \(self.feed.isCameraAvailable ? "present" : "absent", privacy: .public)"
        )

        if let simulated = feed.simulatedUnavailability {
            handle(simulated)
        }

        feed.setScreenRotation(screenRotation)
        feed.refreshOrientation()

        blurEnabled = resolvedBlur
        if let strength = options.blurStrength {
            renderer?.freezeBlur(strength: options.forceNoBlur ? 0 : strength)
        } else {
            renderer?.setBlurEnabled(blurEnabled, animated: true)
        }
        observationGeneration &+= 1
        observePlaces()
        recompute()
    }

    private func stop() {
        isRunning = false
        observationGeneration &+= 1
        feed.stop()
        renderer?.clearCameraTexture()
        renderer?.setBlurEnabled(false, animated: false)
        Self.log.info("stop")
    }

    private func handle(_ failure: ARCameraUnavailability) {
        unavailability = failure
        statusText = failure.title
        Self.log.notice("camera unavailable: \(self.statusText, privacy: .public)")
        isSynthetic = false
        renderer?.setSyntheticTexture(nil)
        cameraLocation = feed.cameraLocation(live: nearby.activeLocation)
        recompute()
    }

    /// Called when the app returns to the foreground: a round trip through Settings should recover
    /// without leaving the page.
    func resumeAfterSettings() {
        guard unavailability == .permissionDenied,
              feed.simulatedUnavailability == nil,
              feed.isAuthorized
        else {
            return
        }
        Self.log.info("camera access granted while in Settings")
        feed.resumeAfterSettings(renderer: renderer)
        unavailability = nil
        cameraLocation = feed.cameraLocation(live: nearby.activeLocation)
        statusText = feed.statusText
        recompute()
    }

    // MARK: - Places observation

    /// Rearms one-shot observation of the shared places model. Each `start()` bumps the generation,
    /// so a registration that fires after `stop()` cannot recompute or rearm itself.
    private func observePlaces() {
        let generation = observationGeneration
        withObservationTracking {
            _ = nearby.allPlaces
            _ = nearby.activeLocation
        } onChange: { [weak self] in
            Task { @MainActor in
                guard let self,
                      self.isRunning,
                      self.observationGeneration == generation
                else { return }
                self.placesChanged()
                self.observePlaces()
            }
        }
    }

    private func placesChanged() {
        cameraLocation = feed.cameraLocation(live: nearby.activeLocation)
        recompute()
    }

    // MARK: - Inputs

    func updateViewport(
        _ size: CGSize,
        displayScale: CGFloat,
        safeAreaInsets: EdgeInsets = EdgeInsets(),
        overlayOrigin: CGPoint = .zero
    ) {
        guard size.width > 0, size.height > 0 else { return }
        self.displayScale = displayScale
        let geometryChanged =
            size != viewport
                || safeAreaInsets != self.safeAreaInsets
                || overlayOrigin != self.overlayOrigin
        viewport = size
        self.safeAreaInsets = safeAreaInsets
        self.overlayOrigin = overlayOrigin
        feed.refreshOrientation()
        if geometryChanged {
            recompute()
        }
    }

    func selectPage(_ page: Int) {
        guard scene.selectPage(page: Int32(page)) else { return }
        recompute()
    }

    /// Debug HUD affordance: forces full-frame blur the same way `-arForceBlur` does.
    func toggleBlur() {
        debugBlurForced.toggle()
        recompute()
    }

    /// `secondarySystemBackground` resolved for the active appearance, eased by `ArBlurAnimator`.
    func updateContrastingColor(for colorScheme: ColorScheme) {
        let style: UIUserInterfaceStyle = colorScheme == .dark ? .dark : .light
        let color = UIColor.secondarySystemBackground.resolvedColor(
            with: UITraitCollection(userInterfaceStyle: style)
        )
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 1
        guard color.getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            var white: CGFloat = 0
            guard color.getWhite(&white, alpha: &alpha) else { return }
            let component = Float(white)
            renderer?.setContrastingColor(red: component, green: component, blue: component)
            return
        }
        renderer?.setContrastingColor(red: Float(red), green: Float(green), blue: Float(blue))
    }

    private func apply(_ matrix: RotationMatrix) {
        let next = scene.updateRotationMatrix(matrix: matrix)
        if options.debugHUD {
            func degrees(_ value: Double) -> String {
                guard value.isFinite else { return "-" }
                return String(format: "%.0f", value)
            }
            orientationText = "az \(degrees(Self.normalizedDegrees(Double(next.azimuth) * 180 / .pi)))"
                + "  pitch \(degrees(Double(next.pitch) * 180 / .pi))"
                + "  roll \(degrees(Double(next.roll) * 180 / .pi))"
        }
        recompute()
    }

    // MARK: - Blur

    private var resolvedBlur: Bool {
        guard !options.forceNoBlur else { return false }
        return options.forcesBlur || debugBlurForced || pitchOutOfRange || sheetObscuresCamera
    }

    private func updateBlurState() {
        let next = resolvedBlur
        guard next != blurEnabled else { return }
        blurEnabled = next
        if options.blurStrength == nil {
            renderer?.setBlurEnabled(next, animated: true)
        }
    }

    // MARK: - Screen rotation

    private func applyScreenRotation(_ rotation: ScreenRotation) {
        feed.setScreenRotation(rotation)
        guard rotation != screenRotation else { return }
        screenRotation = rotation
        recompute()
    }

    // MARK: - Layout

    private func recompute() {
        let frame = scene.evaluate(input: sceneInput())
        pitchOutOfRange = frame.pitchOutOfRange
        currentPage = Int(frame.currentPage)
        totalPages = Int(frame.totalPages)
        pageWindow = frame.pageWindow.map { Int(truncating: $0) }
        updateBlurState()

        let mapped = frame.placements.map { placement in
            ARPlacement(
                id: placement.id,
                name: placement.name,
                category: placement.category,
                distanceMeters: placement.distanceMeters,
                rect: CGRect(
                    x: CGFloat(placement.left),
                    y: CGFloat(placement.top),
                    width: CGFloat(placement.right - placement.left),
                    height: CGFloat(placement.bottom - placement.top)
                ),
                cornerRadius: CGFloat(placement.cornerRadiusPx)
            )
        }
        apply(placements: mapped, layout: frame.layout)
    }

    private func apply(placements: [ARPlacement], layout: MarkerLayoutGeometry) {
        self.placements = placements
        markerCount = placements.count
        if options.debugHUD {
            layoutDebugText = Self.debugLayoutText(
                viewport: viewport,
                layout: layout,
                displayScale: displayScale,
                screenRotation: screenRotation,
                currentPage: currentPage,
                totalPages: totalPages,
                placements: placements
            )
        }

        let scale = displayScale
        // The overlay lays cards out in the safe-area-respecting viewport, while the Metal view
        // ignores the safe area and fills the window. Translate into the drawable's space so the
        // stencil holes land exactly under the cards.
        let origin = overlayOrigin
        pushHoleRects(
            placements.map { placement in
                ARHoleRect(
                    rect: placement.rect
                        .offsetBy(dx: origin.x, dy: origin.y)
                        .applying(CGAffineTransform(scaleX: scale, y: scale)),
                    cornerRadius: Float(placement.cornerRadius * scale)
                )
            }
        )
    }

    private func pushHoleRects(_ rects: [ARHoleRect]) {
        guard rects != lastHoleRects else { return }
        lastHoleRects = rects
        renderer?.setHoleRects(rects)
    }

    private func sceneInput() -> ArSceneInput {
        let usableWidth = max(0, viewport.width - safeAreaInsets.leading - safeAreaInsets.trailing)
        let usableHeight = max(0, viewport.height - safeAreaInsets.top - safeAreaInsets.bottom)
        return ArSceneInput(
            viewportWidthPx: Int32(viewport.width.rounded()),
            viewportHeightPx: Int32(viewport.height.rounded()),
            usableWidth: Float(usableWidth),
            usableHeight: Float(usableHeight),
            topInset: Float(safeAreaInsets.top),
            screenRotation: screenRotation,
            povLocation: cameraLocation,
            places: feed.scenePlaces(live: nearby.allPlaces),
            rotationMatrix: nil,
            orientation: nil,
            previouslyVisibleIds: [],
            isObscured: sheetObscuresCamera
        )
    }

    /// Metrics are blanked when no placement survives, which is exactly the pitch-out-of-range,
    /// sheet-obscured and no-location states; formatting a missing rect would otherwise print a
    /// sentinel or `nan`. The marker geometry stays in the text so a debug run can check the sizing
    /// even when there is nothing to place.
    private static func debugLayoutText(
        viewport: CGSize,
        layout: MarkerLayoutGeometry,
        displayScale: CGFloat,
        screenRotation: ScreenRotation,
        currentPage: Int,
        totalPages: Int,
        placements: [ARPlacement]
    ) -> String {
        let viewportText =
            String(
                format: "vp %.0fx%.0f s%.0f mw %.0f d%d",
                viewport.width,
                viewport.height,
                displayScale,
                Double(layout.markerWidth),
                Int(layout.divisor)
            )
            + " r\(rotationLabel(screenRotation)) p\(currentPage + 1)/\(totalPages)"
        guard !placements.isEmpty else { return "\(viewportText)  no placements" }

        func centre(_ placement: ARPlacement?) -> String {
            guard let placement, placement.rect.midX.isFinite, placement.rect.midY.isFinite else {
                return "-"
            }
            return String(format: "%.0f,%.0f", placement.rect.midX, placement.rect.midY)
        }

        return "\(viewportText)  m0 \(centre(placements.first))  m1 \(centre(placements.dropFirst().first))"
    }

    private static func rotationLabel(_ rotation: ScreenRotation) -> String {
        switch rotation {
        case .rotation0: "0"
        case .rotation90: "90"
        case .rotation180: "180"
        case .rotation270: "270"
        }
    }

    private static func normalizedDegrees(_ degrees: Double) -> Double {
        let wrapped = degrees.truncatingRemainder(dividingBy: 360)
        return wrapped < 0 ? wrapped + 360 : wrapped
    }
}
