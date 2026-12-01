package com.trm.sightline.core.domain.places

import com.trm.sightline.core.common.RequestError
import com.trm.sightline.core.common.location.LocationAuthorization
import com.trm.sightline.core.common.location.LocationProvider
import com.trm.sightline.core.domain.AddressRepository
import com.trm.sightline.core.domain.PlacesRepository
import com.trm.sightline.core.domain.UserPreferencesRepository
import com.trm.sightline.core.model.CustomLocation
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.MapCameraPosition
import com.trm.sightline.core.model.Place
import com.trm.sightline.core.model.PlaceCategory
import com.trm.sightline.core.model.PlaceSearchRadius
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class PlacesCoordinatorTest {
  private val krakow = GeoLocation(latitude = 50.0614, longitude = 19.9366)
  private val warsaw = GeoLocation(latitude = 52.2297, longitude = 21.0122)
  private val krakowAddress = "Kraków, Poland"
  private val savedKrakow =
    CustomLocation(
      latitude = krakow.latitude,
      longitude = krakow.longitude,
      address = krakowAddress,
      timestamp = 1L,
    )

  private val nearPlace =
    Place(
      id = "near",
      name = "Near",
      latitude = 50.0620,
      longitude = 19.9370,
      category = PlaceCategory.FoodDrink,
    )
  private val farPlace =
    Place(
      id = "far",
      name = "Far",
      latitude = 50.1000,
      longitude = 19.9800,
      category = PlaceCategory.FoodDrink,
    )

  @Test
  fun startsWithNoCategoriesAndNoRequests() = runTest {
    val harness = harness()
    runCurrent()

    assertEquals(emptyMap(), harness.coordinator.state.value.places)
    assertEquals(emptyList(), harness.coordinator.state.value.allPlaces)
    assertNull(harness.coordinator.state.value.activeLocation)
    assertEquals(emptyList(), harness.places.queries)
  }

  @Test
  fun togglingACategoryOnShowsLoadingAndFetchesAfterOneSecond() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()
    assertEquals(krakow, harness.coordinator.state.value.activeLocation)

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)

    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )

    runCurrent()
    advanceTimeBy(999.milliseconds)
    runCurrent()
    assertEquals(emptyList(), harness.places.queries)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(
      listOf(
        RecordedPlaceQuery(
          category = PlaceCategory.FoodDrink,
          latitude = krakow.latitude,
          longitude = krakow.longitude,
          radiusMeters = 1_000f,
        ),
      ),
      harness.places.queries,
    )
    assertEquals(
      CategoryPlacesState.Loaded(emptyList()),
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
  }

  @Test
  fun togglingACategoryOnWithoutAnActiveLocationKeepsLoadingUntilTheLocationResolves() = runTest {
    val harness = harness(preferences = StubUserPreferencesRepository(userLocationEnabled = true))
    runCurrent()
    assertNull(harness.coordinator.state.value.activeLocation)

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)

    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )

    advanceTimeBy(1.seconds)
    runCurrent()

    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
    assertEquals(emptyList(), harness.places.queries)

    harness.location.emit(warsaw)
    runCurrent()

    assertEquals(warsaw, harness.coordinator.state.value.activeLocation)
    assertEquals(
      RecordedPlaceQuery(
        category = PlaceCategory.FoodDrink,
        latitude = warsaw.latitude,
        longitude = warsaw.longitude,
        radiusMeters = 1_000f,
      ),
      harness.places.queries.single(),
    )
    assertTrue(
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink] is CategoryPlacesState.Loaded,
    )
  }

  @Test
  fun togglingACategoryOffBeforeTheDebounceCancelsTheRequest() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(500.milliseconds)
    runCurrent()
    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)

    assertNull(harness.coordinator.state.value.places[PlaceCategory.FoodDrink])

    advanceTimeBy(5.seconds)
    runCurrent()

    assertEquals(emptyList(), harness.places.queries)
    assertTrue(harness.coordinator.state.value.places.isEmpty())
  }

  @Test
  fun togglingACategoryOffCancelsAnInFlightRequest() = runTest {
    val harness = harness(preferences = prefsWithKrakow(), places = RecordingPlacesRepository())
    harness.places.latency = 10.seconds
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertEquals(1, harness.places.queries.size)

    advanceTimeBy(2.seconds)
    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(20.seconds)
    runCurrent()

    assertNull(harness.coordinator.state.value.places[PlaceCategory.FoodDrink])
    assertEquals(emptyList(), harness.coordinator.state.value.allPlaces)
  }

  @Test
  fun placesAreSortedByDistanceFromTheActiveLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.results = { listOf(farPlace, nearPlace) }
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()

    assertEquals(
      CategoryPlacesState.Loaded(listOf(nearPlace, farPlace)),
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
  }

  @Test
  fun everyLoadedCategoryFlowsIntoAllPlaces() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.results = { category ->
      listOf(nearPlace.copy(id = category.name, category = category))
    }
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    harness.coordinator.onTogglePlaceCategory(PlaceCategory.Health)
    advanceTimeBy(1.seconds)
    runCurrent()

    assertEquals(
      setOf(PlaceCategory.FoodDrink.name, PlaceCategory.Health.name),
      harness.coordinator.state.value.allPlaces.map(Place::id).toSet(),
    )
  }

  @Test
  fun aTimedOutFetchReportsIoAndClearsTheCategoryAndError() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.latency = 40.seconds
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    advanceTimeBy(34.seconds)
    runCurrent()
    assertNull(harness.coordinator.state.value.error)

    advanceTimeBy(2.seconds)
    runCurrent()

    assertEquals(RequestError.IO, harness.coordinator.state.value.error)
    assertNull(harness.coordinator.state.value.places[PlaceCategory.FoodDrink])

    advanceTimeBy(4.seconds)
    runCurrent()

    assertNull(harness.coordinator.state.value.error)
  }

  @Test
  fun aFailedFetchReportsARequestErrorAndDropsTheCategory() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.failure = { IllegalStateException("boom") }
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()

    assertTrue(harness.coordinator.state.value.error is RequestError.Other)
    assertNull(harness.coordinator.state.value.places[PlaceCategory.FoodDrink])
  }

  @Test
  fun activeLocationPrefersUserLocationAndKeepsTheSavedCustomLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertEquals(true, harness.coordinator.state.value.userLocationEnabled)
    assertNull(harness.coordinator.state.value.activeLocation)

    harness.location.emit(warsaw)
    runCurrent()

    assertEquals(warsaw, harness.coordinator.state.value.userLocation)
    assertEquals(warsaw, harness.coordinator.state.value.activeLocation)
    assertEquals(
      GeoLocation(latitude = krakow.latitude, longitude = krakow.longitude),
      harness.coordinator.state.value.customLocation,
    )

    harness.coordinator.setUserLocationEnabled(false)
    runCurrent()

    assertEquals(krakow, harness.coordinator.state.value.activeLocation)
    assertEquals(krakowAddress, harness.coordinator.state.value.customLocationAddress)
    assertEquals(savedKrakow, harness.preferences.savedCustomLocation)
    assertEquals(emptyList(), harness.preferences.customLocationWrites)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun clearingTheActiveLocationKeepsCategoriesLoadingAndRestoresThemWhenItReturns() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertTrue(
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink] is CategoryPlacesState.Loaded,
    )

    harness.coordinator.setUserLocationEnabled(true)
    runCurrent()

    assertNull(harness.coordinator.state.value.activeLocation)
    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
    assertEquals(emptyList(), harness.coordinator.state.value.allPlaces)

    harness.location.emit(warsaw)
    runCurrent()

    assertEquals(warsaw, harness.coordinator.state.value.activeLocation)
    assertEquals(
      RecordedPlaceQuery(
        category = PlaceCategory.FoodDrink,
        latitude = warsaw.latitude,
        longitude = warsaw.longitude,
        radiusMeters = 1_000f,
      ),
      harness.places.queries.last(),
    )
    assertTrue(
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink] is CategoryPlacesState.Loaded,
    )
  }

  @Test
  fun changingTheSearchRadiusRefetchesActiveCategories() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertEquals(1_000f, harness.places.queries.single().radiusMeters)

    harness.coordinator.setSearchRadius(PlaceSearchRadius.TwoKilometers)

    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
      "A radius refetch kept the stale loaded places on screen.",
    )
    assertEquals(emptyList(), harness.coordinator.state.value.allPlaces)

    runCurrent()

    assertEquals(PlaceSearchRadius.TwoKilometers, harness.coordinator.state.value.searchRadius)
    assertEquals(2_000f, harness.places.queries.last().radiusMeters)
    assertEquals(2, harness.places.queries.size)
    assertEquals(
      listOf(PlaceSearchRadius.TwoKilometers),
      harness.preferences.searchRadiusWrites,
    )
  }

  @Test
  fun movingTheCustomLocationRefetchesActiveCategories() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()

    harness.coordinator.onCustomLocationSearchResultClick(
      CustomLocation(
        latitude = warsaw.latitude,
        longitude = warsaw.longitude,
        address = "Warsaw, Poland",
        timestamp = 2L,
      ),
    )

    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
      "A location refetch kept the stale loaded places on screen.",
    )

    runCurrent()

    assertEquals(warsaw, harness.coordinator.state.value.activeLocation)
    assertEquals(warsaw.latitude, harness.places.queries.last().latitude)
    assertEquals(2, harness.places.queries.size)
  }

  @Test
  fun reverseGeocodingWaitsOneSecondBeforeReportingTheAddress() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    harness.address.address = { _, _ -> "Warsaw, Poland" }
    runCurrent()

    harness.location.emit(warsaw)
    runCurrent()

    assertEquals(warsaw, harness.coordinator.state.value.userLocation)
    assertEquals(
      LocationAddressState.Loading(""),
      harness.coordinator.state.value.userLocationAddress,
    )

    advanceTimeBy(999.milliseconds)
    runCurrent()
    assertEquals(emptyList(), harness.address.reverseGeocodeCalls)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(warsaw.latitude to warsaw.longitude, harness.address.reverseGeocodeCalls.single())
    assertEquals(
      LocationAddressState.Loaded("Warsaw, Poland"),
      harness.coordinator.state.value.userLocationAddress,
    )
  }

  @Test
  fun aNewUserLocationKeepsThePreviousAddressWhileGeocoding() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    harness.address.address = { _, _ -> "Warsaw, Poland" }
    runCurrent()

    harness.location.emit(warsaw)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertEquals(
      LocationAddressState.Loaded("Warsaw, Poland"),
      harness.coordinator.state.value.userLocationAddress,
    )

    harness.location.emit(krakow)
    runCurrent()

    assertEquals(
      LocationAddressState.Loading("Warsaw, Poland"),
      harness.coordinator.state.value.userLocationAddress,
    )
  }

  @Test
  fun togglingOneCategoryOffLeavesTheOtherCategoriesLoaded() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.results = { category ->
      listOf(nearPlace.copy(id = category.name, category = category))
    }
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    harness.coordinator.onTogglePlaceCategory(PlaceCategory.Health)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertEquals(2, harness.coordinator.state.value.places.size)

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)

    assertEquals(setOf(PlaceCategory.Health), harness.coordinator.state.value.places.keys)
    assertEquals(
      listOf(PlaceCategory.Health.name),
      harness.coordinator.state.value.allPlaces.map(Place::id),
    )
  }

  @Test
  fun aNewUserLocationRestartsThePendingReverseGeocode() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()

    harness.location.emit(krakow)
    runCurrent()
    advanceTimeBy(500.milliseconds)
    harness.location.emit(warsaw)
    runCurrent()
    advanceTimeBy(999.milliseconds)
    runCurrent()

    assertEquals(emptyList(), harness.address.reverseGeocodeCalls)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(warsaw.latitude to warsaw.longitude, harness.address.reverseGeocodeCalls.single())
  }

  @Test
  fun turningLocationServicesOffDisablesUserLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertEquals(true, harness.coordinator.state.value.userLocationEnabled)

    harness.location.setLocationEnabled(false)
    runCurrent()

    assertEquals(false, harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun refreshLocationSettingsRestartsTheLocationServicesObservation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertEquals(1, harness.location.locationEnabledSubscriptions)

    harness.coordinator.refreshLocationSettings()
    runCurrent()

    assertEquals(2, harness.location.locationEnabledSubscriptions)

    harness.location.setLocationEnabled(false)
    runCurrent()

    assertEquals(false, harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun consolidatedStateReflectsLocationAuthorization() = runTest {
    val harness = harness()
    runCurrent()
    assertEquals(LocationAuthorization.Granted, harness.coordinator.state.value.authorization)
    assertFalse(harness.coordinator.state.value.isLocationDenied)

    harness.location.setAuthorization(LocationAuthorization.Denied)
    runCurrent()

    assertEquals(LocationAuthorization.Denied, harness.coordinator.state.value.authorization)
    assertTrue(harness.coordinator.state.value.isLocationDenied)
  }

  @Test
  fun consolidatedStateReflectsLocationServicesAvailability() = runTest {
    val harness = harness()
    runCurrent()
    assertTrue(harness.coordinator.state.value.isLocationServicesEnabled)

    harness.location.setLocationEnabled(false)
    runCurrent()

    assertFalse(harness.coordinator.state.value.isLocationServicesEnabled)
  }

  @Test
  fun deniedAuthorizationAutomaticallyDisablesUserLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertTrue(harness.coordinator.state.value.userLocationEnabled)

    harness.location.setAuthorization(LocationAuthorization.Denied)
    runCurrent()

    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun restrictedAuthorizationAutomaticallyDisablesUserLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertTrue(harness.coordinator.state.value.userLocationEnabled)

    harness.location.setAuthorization(LocationAuthorization.Restricted)
    runCurrent()

    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun enablingUserLocationWhileDeniedImmediatelyDisablesIt() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.location.setAuthorization(LocationAuthorization.Denied)
    runCurrent()

    harness.coordinator.setUserLocationEnabled(true)
    runCurrent()

    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(false, harness.preferences.userLocationEnabledWrites.last())
  }

  @Test
  fun aRevokedAuthorizationOnStartupDisablesUserLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    harness.location.setAuthorization(LocationAuthorization.Denied)
    runCurrent()

    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun enablingUserLocationWhileServicesAreOffImmediatelyDisablesIt() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.location.setLocationEnabled(false)
    runCurrent()

    harness.coordinator.setUserLocationEnabled(true)
    runCurrent()

    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(false, harness.preferences.userLocationEnabledWrites.last())
  }

  @Test
  fun refreshLocationSettingsReReadsLocationServicesAvailability() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()
    assertTrue(harness.coordinator.state.value.isLocationServicesEnabled)

    harness.location.setPlatformLocationEnabled(false)
    runCurrent()
    assertTrue(
      harness.coordinator.state.value.isLocationServicesEnabled,
      "A platform-only change should stay invisible until the flow is collected again.",
    )
    assertTrue(harness.coordinator.state.value.userLocationEnabled)

    harness.coordinator.refreshLocationSettings()
    runCurrent()

    assertFalse(harness.coordinator.state.value.isLocationServicesEnabled)
    assertFalse(harness.coordinator.state.value.userLocationEnabled)
    assertEquals(listOf(false), harness.preferences.userLocationEnabledWrites)
  }

  @Test
  fun isLocationDeniedCoversDeniedAndRestrictedOnly() {
    assertFalse(PlacesUiState().isLocationDenied)
    assertFalse(PlacesUiState(authorization = LocationAuthorization.Granted).isLocationDenied)
    assertFalse(PlacesUiState(authorization = LocationAuthorization.NotDetermined).isLocationDenied)
    assertTrue(PlacesUiState(authorization = LocationAuthorization.Denied).isLocationDenied)
    assertTrue(PlacesUiState(authorization = LocationAuthorization.Restricted).isLocationDenied)
  }

  @Test
  fun customLocationSearchValidatesTheTrimmedQueryLength() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.setCustomLocationAddress("")
    assertEquals(
      CustomLocationSearchState.Idle,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    harness.coordinator.setCustomLocationAddress("   ")
    assertEquals(
      CustomLocationSearchState.Idle,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    harness.coordinator.setCustomLocationAddress("ab")
    assertEquals(
      CustomLocationSearchState.QueryTooShort,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    advanceTimeBy(5.seconds)
    runCurrent()

    assertEquals(emptyList(), harness.address.searchCalls)
  }

  @Test
  fun customLocationSearchDebouncesAndLoadsTheResults() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    val results =
      listOf(
        CustomLocation(
          latitude = warsaw.latitude,
          longitude = warsaw.longitude,
          address = "Warsaw, Poland",
          timestamp = 2L,
        ),
      )
    harness.address.results = results
    runCurrent()

    harness.coordinator.setCustomLocationAddress("  wars  ")

    assertEquals(
      CustomLocationSearchState.Loading,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    runCurrent()
    advanceTimeBy(999.milliseconds)
    runCurrent()
    assertEquals(emptyList(), harness.address.searchCalls)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(
      RecordedAddressQuery(query = "wars", limit = 100),
      harness.address.searchCalls.single(),
    )
    assertEquals(
      CustomLocationSearchState.Loaded(results),
      harness.coordinator.state.value.customLocationSearchResults,
    )
  }

  @Test
  fun typingAgainRestartsThePendingCustomLocationSearch() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.setCustomLocationAddress("kra")
    advanceTimeBy(500.milliseconds)
    harness.coordinator.setCustomLocationAddress("krakow")
    advanceTimeBy(999.milliseconds)
    runCurrent()

    assertEquals(emptyList(), harness.address.searchCalls)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(
      RecordedAddressQuery(query = "krakow", limit = 100),
      harness.address.searchCalls.single(),
    )
  }

  @Test
  fun selectingACustomLocationSearchResultPersistsAndActivatesIt() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()
    val selection =
      CustomLocation(
        latitude = warsaw.latitude,
        longitude = warsaw.longitude,
        address = "Warsaw, Poland",
        timestamp = 2L,
      )

    harness.coordinator.onCustomLocationSearchResultClick(selection)
    runCurrent()

    assertEquals(
      GeoLocation(latitude = warsaw.latitude, longitude = warsaw.longitude),
      harness.coordinator.state.value.activeLocation,
    )
    assertEquals("Warsaw, Poland", harness.coordinator.state.value.customLocationAddress)
    assertEquals(
      CustomLocationSearchState.Idle,
      harness.coordinator.state.value.customLocationSearchResults,
    )
    assertEquals(listOf(selection), harness.preferences.customLocationWrites)
  }

  @Test
  fun editingTheCustomLocationSearchKeepsCategoriesLoadingAndCancelRestoresThem() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertTrue(
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink] is CategoryPlacesState.Loaded,
    )

    harness.coordinator.setCustomLocationAddress("Warsaw")
    runCurrent()

    assertNull(harness.coordinator.state.value.activeLocation)
    assertNull(harness.coordinator.state.value.customLocation)
    assertEquals(
      CategoryPlacesState.Loading,
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
    assertEquals(emptyList(), harness.coordinator.state.value.allPlaces)

    harness.coordinator.cancelCustomLocationSearch()
    runCurrent()

    assertEquals(krakow, harness.coordinator.state.value.activeLocation)
    assertEquals(krakowAddress, harness.coordinator.state.value.customLocationAddress)
    assertEquals(
      CustomLocationSearchState.Idle,
      harness.coordinator.state.value.customLocationSearchResults,
    )
    assertTrue(
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink] is CategoryPlacesState.Loaded,
    )
  }

  @Test
  fun saveMapPositionPersistsAfterOneSecondOfQuiet() = runTest {
    val harness = harness()
    val first =
      MapCameraPosition(latitude = 50.0, longitude = 19.9, zoom = 12.0, bearing = 0.0, pitch = 0.0)
    val second =
      MapCameraPosition(latitude = 50.1, longitude = 20.0, zoom = 13.0, bearing = 10.0, pitch = 5.0)
    runCurrent()

    harness.coordinator.saveMapPosition(first)
    advanceTimeBy(500.milliseconds)
    harness.coordinator.saveMapPosition(second)
    advanceTimeBy(999.milliseconds)
    runCurrent()

    assertEquals(emptyList(), harness.preferences.lastMapPositionWrites)

    advanceTimeBy(1.milliseconds)
    runCurrent()

    assertEquals(listOf(second), harness.preferences.lastMapPositionWrites)
    assertEquals(second, harness.coordinator.state.value.lastMapPosition)
  }

  @Test
  fun consolidatedStateBundlesLoadedCategories() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()

    val state = harness.coordinator.state.value
    assertEquals(
      mapOf(PlaceCategory.FoodDrink to CategoryPlacesState.Loaded(emptyList())),
      state.places,
    )
    assertEquals(emptyList(), state.allPlaces)
    assertEquals(krakow, state.activeLocation)
    assertEquals(krakow, state.customLocation)
    assertEquals(krakowAddress, state.customLocationAddress)
    assertEquals(false, state.userLocationEnabled)
    assertEquals(PlaceSearchRadius.OneKilometer, state.searchRadius)
  }

  @Test
  fun consolidatedStateTracksActiveLocationAcrossUserAndCustomLocation() = runTest {
    val harness = harness(preferences = prefsWithKrakow(userLocationEnabled = true))
    runCurrent()

    val beforeFix = harness.coordinator.state.value
    assertNull(beforeFix.activeLocation)
    assertNull(beforeFix.userLocation)
    assertEquals(krakow, beforeFix.customLocation)
    assertEquals(true, beforeFix.userLocationEnabled)

    harness.location.emit(warsaw)
    runCurrent()

    val tracking = harness.coordinator.state.value
    assertEquals(warsaw, tracking.userLocation)
    assertEquals(warsaw, tracking.activeLocation)
    assertEquals(krakow, tracking.customLocation)

    harness.coordinator.setUserLocationEnabled(false)
    runCurrent()

    val custom = harness.coordinator.state.value
    assertEquals(false, custom.userLocationEnabled)
    assertNull(custom.userLocation)
    assertEquals(krakow, custom.activeLocation)
    assertEquals(krakow, custom.customLocation)
  }

  @Test
  fun consolidatedStateReflectsSearchRadiusChanges() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    harness.places.latency = 2.seconds
    runCurrent()

    harness.coordinator.onTogglePlaceCategory(PlaceCategory.FoodDrink)
    advanceTimeBy(1.seconds)
    runCurrent()
    assertEquals(PlaceSearchRadius.OneKilometer, harness.coordinator.state.value.searchRadius)

    harness.coordinator.setSearchRadius(PlaceSearchRadius.TwoKilometers)
    runCurrent()

    val state = harness.coordinator.state.value
    assertEquals(PlaceSearchRadius.TwoKilometers, state.searchRadius)
    assertEquals(
      CategoryPlacesState.Loading,
      state.places[PlaceCategory.FoodDrink],
      "The consolidated state kept stale places while the radius refetch was in flight.",
    )
    assertEquals(emptyList(), state.allPlaces)
    assertEquals(2_000f, harness.places.queries.last().radiusMeters)

    advanceTimeBy(2.seconds)
    runCurrent()

    assertEquals(
      CategoryPlacesState.Loaded(emptyList()),
      harness.coordinator.state.value.places[PlaceCategory.FoodDrink],
    )
  }

  @Test
  fun consolidatedStateReflectsCustomLocationSearchChanges() = runTest {
    val harness = harness(preferences = prefsWithKrakow())
    val results =
      listOf(
        CustomLocation(
          latitude = warsaw.latitude,
          longitude = warsaw.longitude,
          address = "Warsaw, Poland",
          timestamp = 2L,
        ),
      )
    harness.address.results = results
    runCurrent()

    harness.coordinator.setCustomLocationAddress("ab")
    runCurrent()

    val tooShort = harness.coordinator.state.value
    assertEquals("ab", tooShort.customLocationAddress)
    assertEquals(CustomLocationSearchState.QueryTooShort, tooShort.customLocationSearchResults)
    assertNull(tooShort.activeLocation)

    harness.coordinator.setCustomLocationAddress("")
    runCurrent()
    assertEquals(
      CustomLocationSearchState.Idle,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    harness.coordinator.setCustomLocationAddress("wars")
    runCurrent()
    assertEquals(
      CustomLocationSearchState.Loading,
      harness.coordinator.state.value.customLocationSearchResults,
    )

    advanceTimeBy(1.seconds)
    runCurrent()

    val loaded = harness.coordinator.state.value
    assertEquals("wars", loaded.customLocationAddress)
    assertEquals(CustomLocationSearchState.Loaded(results), loaded.customLocationSearchResults)
    assertNull(loaded.activeLocation)
  }

  private fun TestScope.harness(
    places: RecordingPlacesRepository = RecordingPlacesRepository(),
    address: RecordingAddressRepository = RecordingAddressRepository(),
    preferences: StubUserPreferencesRepository = StubUserPreferencesRepository(),
    location: StubLocationProvider = StubLocationProvider(),
  ): Harness =
    Harness(
      coordinator =
        PlacesCoordinator(
          placesRepository = places,
          addressRepository = address,
          userPreferencesRepository = preferences,
          locationProvider = location,
          scope = backgroundScope,
        ),
      places = places,
      address = address,
      preferences = preferences,
      location = location,
    )

  private fun prefsWithKrakow(userLocationEnabled: Boolean = false) =
    StubUserPreferencesRepository(
      customLocation = savedKrakow,
      userLocationEnabled = userLocationEnabled,
    )
}

private class Harness(
  val coordinator: PlacesCoordinator,
  val places: RecordingPlacesRepository,
  val address: RecordingAddressRepository,
  val preferences: StubUserPreferencesRepository,
  val location: StubLocationProvider,
)

private data class RecordedPlaceQuery(
  val category: PlaceCategory,
  val latitude: Double,
  val longitude: Double,
  val radiusMeters: Float,
)

private data class RecordedAddressQuery(val query: String, val limit: Int)

private class RecordingPlacesRepository : PlacesRepository {
  val queries = mutableListOf<RecordedPlaceQuery>()
  var results: (PlaceCategory) -> List<Place> = { emptyList() }
  var latency: Duration = Duration.ZERO
  var failure: (PlaceCategory) -> Exception? = { null }

  override suspend fun fetchPlaces(
    category: PlaceCategory,
    latitude: Double,
    longitude: Double,
    radiusMeters: Float,
  ): List<Place> {
    queries += RecordedPlaceQuery(category, latitude, longitude, radiusMeters)
    if (latency > Duration.ZERO) delay(latency)
    failure(category)?.let { throw it }
    return results(category)
  }
}

private class RecordingAddressRepository : AddressRepository {
  val reverseGeocodeCalls = mutableListOf<Pair<Double, Double>>()
  val searchCalls = mutableListOf<RecordedAddressQuery>()
  var address: (Double, Double) -> String? = { latitude, longitude -> "$latitude,$longitude" }
  var results: List<CustomLocation> = emptyList()
  var latency: Duration = Duration.ZERO

  override suspend fun getAddress(latitude: Double, longitude: Double): String? {
    reverseGeocodeCalls += latitude to longitude
    if (latency > Duration.ZERO) delay(latency)
    return address(latitude, longitude)
  }

  override suspend fun search(query: String, limit: Int): List<CustomLocation> {
    searchCalls += RecordedAddressQuery(query, limit)
    if (latency > Duration.ZERO) delay(latency)
    return results
  }
}

private class StubUserPreferencesRepository(
  customLocation: CustomLocation? = null,
  userLocationEnabled: Boolean = false,
  lastMapPosition: MapCameraPosition? = null,
  searchRadius: PlaceSearchRadius = PlaceSearchRadius.OneKilometer,
) : UserPreferencesRepository {
  private val customLocation = MutableStateFlow(customLocation)
  private val userLocationEnabled = MutableStateFlow(userLocationEnabled)
  private val lastMapPosition = MutableStateFlow(lastMapPosition)
  private val searchRadius = MutableStateFlow(searchRadius)

  val customLocationWrites = mutableListOf<CustomLocation>()
  val userLocationEnabledWrites = mutableListOf<Boolean>()
  val lastMapPositionWrites = mutableListOf<MapCameraPosition>()
  val searchRadiusWrites = mutableListOf<PlaceSearchRadius>()

  val savedCustomLocation: CustomLocation?
    get() = customLocation.value

  override fun getCustomLocation(): Flow<CustomLocation?> = customLocation

  override fun getUserLocationEnabled(): Flow<Boolean> = userLocationEnabled

  override fun getLastMapPosition(): Flow<MapCameraPosition?> = lastMapPosition

  override fun getSearchRadius(): Flow<PlaceSearchRadius> = searchRadius

  override suspend fun setCustomLocation(customLocation: CustomLocation) {
    customLocationWrites += customLocation
    this.customLocation.value = customLocation
  }

  override suspend fun setUserLocationEnabled(userLocationEnabled: Boolean) {
    userLocationEnabledWrites += userLocationEnabled
    this.userLocationEnabled.value = userLocationEnabled
  }

  override suspend fun setLastMapPosition(position: MapCameraPosition) {
    lastMapPositionWrites += position
    lastMapPosition.value = position
  }

  override suspend fun setSearchRadius(radius: PlaceSearchRadius) {
    searchRadiusWrites += radius
    searchRadius.value = radius
  }

  override suspend fun reset() {
    customLocation.value = null
    userLocationEnabled.value = false
    lastMapPosition.value = null
    searchRadius.value = PlaceSearchRadius.OneKilometer
  }
}

private class StubLocationProvider : LocationProvider {
  private val updates = MutableSharedFlow<GeoLocation>(extraBufferCapacity = 8)
  private val locationEnabled = MutableStateFlow(true)
  private val authorization = MutableStateFlow<LocationAuthorization>(LocationAuthorization.Granted)
  private var platformLocationEnabled = true

  var locationEnabledSubscriptions = 0
    private set

  fun emit(location: GeoLocation) {
    updates.tryEmit(location)
  }

  fun setLocationEnabled(enabled: Boolean) {
    platformLocationEnabled = enabled
    locationEnabled.value = enabled
  }

  /** Mirrors `CLLocationManager.locationServicesEnabled()`: only observed on the next collection. */
  fun setPlatformLocationEnabled(enabled: Boolean) {
    platformLocationEnabled = enabled
  }

  fun setAuthorization(authorization: LocationAuthorization) {
    this.authorization.value = authorization
  }

  override fun locationUpdates(): Flow<GeoLocation> = updates

  override fun isLocationEnabled(): Flow<Boolean> = flow {
    locationEnabledSubscriptions++
    locationEnabled.value = platformLocationEnabled
    emitAll(locationEnabled)
  }

  override val authorizationState: Flow<LocationAuthorization> = authorization
}
