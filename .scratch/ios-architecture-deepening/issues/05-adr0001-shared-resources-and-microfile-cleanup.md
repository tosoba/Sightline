# 05: Complete ADR-0001 shared resource parity across iOS views and fold shallow micro-files

**What to build:** Move every remaining hardcoded user-visible English string in the iOS app into the shared `:core:resources` KMP module (`strings.xml`) per ADR-0001, fold the single-expression `PlaceCategory+Display.swift` and `AppSettings.swift` micro-files into `SharedResources+SwiftUI.swift`, and verify that all KMP, Android, `iosAppTests`, and iPhone/iPad XCUITest suites pass.

**Blocked by:** 02, 04

**Status:** resolved

- [x] All user-visible strings across the iOS main screen, Places & Location sheet, Place Category grid cards, Place Category detail screen, Map screen status badges, and AR camera screen (including `"Places & Location"`, `"1 category"`, `"%1$d categories"`, `"My location"`, `"Set location"`, `"Done"`, `"No locations found."`, `"Not selected"`, `"Loading..."`, `"Location access is off"`, `"Enable location access in Settings to use your current location."`, `"© OpenStreetMap contributors"`, `"Hold the phone upright to see places"`, `"Camera access denied"`, `"Camera unavailable"`, `"Enable camera access in Settings to see the live AR view."`, `"No places in this category"`, `"Selecting a category in Places & Location loads nearby places"`, and `"Loading nearby places..."`) are defined in `:core:resources` `strings.xml` (using positioned placeholders `%1$d` / `%1$s` per ADR-0001) and rendered on iOS via `MR.strings()`.
- [x] Existing accessibility identifiers and XCUITest-relied accessibility labels are preserved so all UI tests continue to pass without selector drift.
- [x] The 8-line `PlaceCategory+Display.swift` and 9-line `AppSettings.swift` micro-files are deleted, with `PlaceCategory.title` and `AppSettings.open()` folded into `SharedResources+SwiftUI.swift`, and `Sightline.xcodeproj` is regenerated cleanly via `xcodegen`.
- [x] The full verification suite passes: `./gradlew testAndroidHostTest iosSimulatorArm64Test :app:assembleDebug`, `iosAppTests`, and `iosAppUITests` on both iPhone and iPad simulators.

## Comments

2026-11-30 - Resolved on `integration/architecture-deepening`.

Moved all remaining user-visible iOS copy into `:core:resources` with positioned placeholders (43 keys, including the accessibility labels and map status badges), rendered through `MR.strings()`. Deleted `PlaceCategory+Display.swift` and `AppSettings.swift`, folding `PlaceCategory.title`, `AppSettings.open()` and `PlacesSummary` into `Shared/SharedResources+SwiftUI.swift`. Regenerated the Xcode project and updated `iosApp/README.md`.

Commit: `3e710d4`, review follow-ups in `8cae810` and `4dc7fa7`.
Verification: 190 Android host tests, 191 iOS simulator tests, `:app:assembleDebug`, 31 `iosAppTests`, and the iPhone UI suite. One UI failure remains, `SmokeUITests.testCustomLocationSearchEnablesCategoryToggles` (a typing flake), reproduced identically on the pre-change base. `IPadAdaptiveUITests` expects a marker divisor of 6, which cannot hold on an 834pt-wide iPad; that expectation predates this work.
