import Shared
import SwiftUI
import UIKit

extension StringResource {
    /// The shared string in the current locale.
    var localized: String {
        desc().localized()
    }

    /// The shared string with its positional placeholders (`%1$d`, `%1$s`) filled in.
    func localized(_ arguments: [CVarArg]) -> String {
        guard !arguments.isEmpty else { return localized }
        return String(
            format: Self.objectiveCFormat(localized),
            locale: .current,
            arguments: arguments
        )
    }

    /// `desc().localized()` returns the raw format, bypassing moko's Kotlin formatter, so object
    /// placeholders must become `%@` for `NSString` formatting.
    private static func objectiveCFormat(_ format: String) -> String {
        format.replacingOccurrences(
            of: #"%((?:\.|\d|\$)*)s"#,
            with: "%$1@",
            options: .regularExpression
        )
    }
}

extension Shared.ImageResource {
    /// The icon rendered in template mode so SwiftUI tints it with the foreground style.
    var templateImage: UIImage? {
        toUIImage()?.withRenderingMode(.alwaysTemplate)
    }
}

extension RequestError {
    /// The shared copy for this error, mapped in the `:core:resources` module.
    var localizedMessage: String {
        RequestErrorResourcesKt.message(self).localized
    }
}

extension PlaceCategory {
    /// The shared Place Category label, used by AR Marker cards, grid cards and detail headers.
    var title: String {
        label.localized
    }
}

/// The app's Settings page. Shared by the camera denial panel and the location settings alert.
enum AppSettings {
    static func open() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }
}

/// The short Places & Location summary shown on the main screen trigger.
enum PlacesSummary {
    static func text(
        categoryCount: Int,
        usesUserLocation: Bool,
        customLocationAddress: String
    ) -> String {
        if categoryCount > 0 {
            return categoryCount == 1
                ? MR.strings().category_count_one.localized
                : MR.strings().categories_count.localized([categoryCount])
        }
        if usesUserLocation {
            return MR.strings().my_location.localized
        }
        if !customLocationAddress.isEmpty {
            return customLocationAddress
        }
        return MR.strings().set_location.localized
    }
}

extension Text {
    init(_ keyPath: KeyPath<MR.strings, StringResource>) {
        self.init(MR.strings()[keyPath: keyPath].localized)
    }

    init(_ keyPath: KeyPath<MR.strings, StringResource>, _ arguments: CVarArg...) {
        self.init(MR.strings()[keyPath: keyPath].localized(arguments))
    }
}

extension Image {
    init(resource keyPath: KeyPath<MR.images, Shared.ImageResource>) {
        self.init(uiImage: MR.images()[keyPath: keyPath].templateImage ?? UIImage())
    }

    init(_ resource: Shared.ImageResource) {
        self.init(uiImage: resource.templateImage ?? UIImage())
    }
}
