import Shared
import Testing
@testable import Sightline

@Suite
struct SharedStringsTests {
    @Test
    func placesSummaryJoinsTheSheetTitleAndTheSummary() {
        let label = MR.strings().places_summary.localized([
            MR.strings().places_and_location.localized,
            "My location",
        ])

        #expect(label == "Places & Location, My location")
    }

    @Test
    func categoryCardLabelJoinsTheTitleAndTheSubtitle() {
        let label = MR.strings().open_category.localized(["Sights & landmarks", "Not selected"])

        #expect(label == "Open Sights & landmarks, Not selected")
    }

    @Test
    func singlePlaceholderStringsFillTheirPositionalArgument() {
        #expect(MR.strings().categories_count.localized([3]) == "3 categories")
        #expect(MR.strings().page.localized([2]) == "Page 2")
        #expect(MR.strings().search_radius.localized(["2 km"]) == "Search radius, 2 km")
        #expect(MR.strings().open_in_maps.localized(["Wawel"]) == "Open Wawel in Maps")
        #expect(MR.strings().toggle_category.localized(["Food & drink"]) == "Toggle Food & drink")
    }
}

@Suite
struct PlacesSummaryTests {
    @Test
    func aSingleCategoryReadsAsOneCategory() {
        #expect(
            PlacesSummary.text(
                categoryCount: 1,
                usesUserLocation: true,
                customLocationAddress: ""
            ) == "1 category"
        )
    }

    @Test
    func severalCategoriesReadAsACount() {
        #expect(
            PlacesSummary.text(
                categoryCount: 4,
                usesUserLocation: false,
                customLocationAddress: "Wawel"
            ) == "4 categories"
        )
    }

    @Test
    func withoutCategoriesTheSummaryDescribesTheLocation() {
        #expect(
            PlacesSummary.text(
                categoryCount: 0,
                usesUserLocation: true,
                customLocationAddress: ""
            ) == "My location"
        )
        #expect(
            PlacesSummary.text(
                categoryCount: 0,
                usesUserLocation: false,
                customLocationAddress: "Wawel 5, Krakow"
            ) == "Wawel 5, Krakow"
        )
        #expect(
            PlacesSummary.text(
                categoryCount: 0,
                usesUserLocation: false,
                customLocationAddress: ""
            ) == "Set location"
        )
    }
}
