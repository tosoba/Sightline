package com.trm.sightline.core.domain.places

import com.trm.sightline.core.common.RequestError
import com.trm.sightline.core.common.location.LocationAuthorization
import com.trm.sightline.core.common.location.LocationProvider
import com.trm.sightline.core.common.location.isDeniedOrRestricted
import com.trm.sightline.core.common.toRequestError
import com.trm.sightline.core.domain.AddressRepository
import com.trm.sightline.core.domain.PlacesRepository
import com.trm.sightline.core.domain.UserPreferencesRepository
import com.trm.sightline.core.model.CustomLocation
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.MapCameraPosition
import com.trm.sightline.core.model.Place
import com.trm.sightline.core.model.PlaceCategory
import com.trm.sightline.core.model.PlaceSearchRadius
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Owns the reactive places, location, and custom-location-search state shared by Android and iOS.
 * The consolidated [state] snapshot is the only observable output; the intents below mutate it.
 *
 * Intents are expected to be invoked from the main thread; every effect runs on [scope].
 */
class PlacesCoordinator(
  private val placesRepository: PlacesRepository,
  private val addressRepository: AddressRepository,
  private val userPreferencesRepository: UserPreferencesRepository,
  private val locationProvider: LocationProvider,
  private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
) {
  private val _state = MutableStateFlow(PlacesUiState())
  val state: StateFlow<PlacesUiState> = _state.asStateFlow()

  private val userLocationEnabled: Flow<Boolean> =
    state.map { it.userLocationEnabled }.distinctUntilChanged()

  private val activeCategories = mutableSetOf<PlaceCategory>()
  private val fetchJobs = mutableMapOf<PlaceCategory, Job>()
  private var errorClearJob: Job? = null
  private var customLocationSearchJob: Job? = null
  private var mapPositionSaveJob: Job? = null
  private var locationServicesJob: Job? = null
  private var persistedCustomLocation: CustomLocation? = null
  private var isEditingCustomLocationAddress = false

  init {
    scope.launch { observeCustomLocationPreference() }
    scope.launch { observeUserLocationEnabledPreference() }
    scope.launch { observeSearchRadiusPreference() }
    scope.launch { observeLastMapPositionPreference() }
    scope.launch { observeAuthorization() }
    scope.launch { observeUserLocationEnabledAvailability() }
    locationServicesJob = scope.launch { observeLocationServices() }
    scope.launch { observeUserLocation() }
  }

  fun onTogglePlaceCategory(category: PlaceCategory) {
    if (activeCategories.contains(category)) deactivate(category) else activate(category)
  }

  fun setUserLocationEnabled(enabled: Boolean) {
    if (state.value.userLocationEnabled != enabled) {
      _state.update { it.copy(userLocationEnabled = enabled) }
      updateActiveLocation()
    }
    persist { userPreferencesRepository.setUserLocationEnabled(enabled) }
  }

  fun setSearchRadius(radius: PlaceSearchRadius) {
    if (state.value.searchRadius != radius) {
      _state.update { it.copy(searchRadius = radius) }
      refreshActiveCategories()
    }
    persist { userPreferencesRepository.setSearchRadius(radius) }
  }

  fun setCustomLocationAddress(query: String) {
    isEditingCustomLocationAddress = true
    _state.update { it.copy(customLocationAddress = query) }
    updateCustomLocation(null)
    searchCustomLocation(query)
  }

  fun onCustomLocationSearchResultClick(location: CustomLocation) {
    isEditingCustomLocationAddress = false
    customLocationSearchJob?.cancel()
    _state.update {
      it.copy(
        customLocationSearchResults = CustomLocationSearchState.Idle,
        customLocationAddress = location.address,
      )
    }
    updateCustomLocation(GeoLocation(latitude = location.latitude, longitude = location.longitude))
    persist { userPreferencesRepository.setCustomLocation(location) }
  }

  fun cancelCustomLocationSearch() {
    isEditingCustomLocationAddress = false
    customLocationSearchJob?.cancel()
    _state.update { it.copy(customLocationSearchResults = CustomLocationSearchState.Idle) }

    val persisted = persistedCustomLocation
    if (persisted == null) {
      _state.update { it.copy(customLocationAddress = "") }
      updateCustomLocation(null)
      return
    }
    _state.update { it.copy(customLocationAddress = persisted.address) }
    updateCustomLocation(
      GeoLocation(latitude = persisted.latitude, longitude = persisted.longitude),
    )
  }

  fun saveMapPosition(position: MapCameraPosition) {
    mapPositionSaveJob?.cancel()
    mapPositionSaveJob = scope.launch {
      delay(MAP_POSITION_SAVE_DEBOUNCE)
      writePreferences { userPreferencesRepository.setLastMapPosition(position) }
    }
  }

  /**
   * Re-reads the platform location-services switch by restarting its observation. Providers without
   * change notifications (the iOS location provider) only report the current value when collected
   * again, and the restart keeps the auto-disable behavior when services stay off.
   */
  fun refreshLocationSettings() {
    locationServicesJob?.cancel()
    locationServicesJob = scope.launch { observeLocationServices() }
  }

  private suspend fun observeCustomLocationPreference() {
    userPreferencesRepository.getCustomLocation().filterNotNull().distinctUntilChanged().collect {
      persisted ->
      persistedCustomLocation = persisted
      if (!isEditingCustomLocationAddress) {
        _state.update { it.copy(customLocationAddress = persisted.address) }
      }
      updateCustomLocation(
        GeoLocation(latitude = persisted.latitude, longitude = persisted.longitude),
      )
    }
  }

  private suspend fun observeUserLocationEnabledPreference() {
    userPreferencesRepository.getUserLocationEnabled().distinctUntilChanged().collect { enabled ->
      if (state.value.userLocationEnabled == enabled) return@collect
      _state.update { it.copy(userLocationEnabled = enabled) }
      updateActiveLocation()
    }
  }

  private suspend fun observeSearchRadiusPreference() {
    userPreferencesRepository.getSearchRadius().distinctUntilChanged().collect { radius ->
      val changed = state.value.searchRadius != radius
      _state.update { it.copy(searchRadius = radius) }
      if (changed) refreshActiveCategories()
    }
  }

  private suspend fun observeLastMapPositionPreference() {
    userPreferencesRepository.getLastMapPosition().distinctUntilChanged().collect { position ->
      _state.update { it.copy(lastMapPosition = position) }
    }
  }

  private suspend fun observeAuthorization() {
    locationProvider.authorizationState.collect(::applyAuthorization)
  }

  /**
   * Re-reads authorization whenever User Location is switched on. Android permission grants are not
   * broadcast, so the provider's first emission can be stale by the time the user enables it.
   */
  private suspend fun observeUserLocationEnabledAvailability() {
    userLocationEnabled.collect { enabled ->
      if (!enabled) return@collect
      val authorization = locationProvider.authorizationState.firstOrNull()
      if (authorization != null) applyAuthorization(authorization)
    }
  }

  private fun applyAuthorization(authorization: LocationAuthorization) {
    _state.update { it.copy(authorization = authorization) }
    if (state.value.userLocationEnabled && authorization.isDeniedOrRestricted) disableUserLocation()
  }

  private suspend fun observeLocationServices() {
    combine(locationProvider.isLocationEnabled(), userLocationEnabled) { enabled, wanted ->
        enabled to wanted
      }
      .distinctUntilChanged()
      .collect { (enabled, wanted) ->
        _state.update { it.copy(isLocationServicesEnabled = enabled) }
        if (!enabled && wanted) disableUserLocation()
      }
  }

  private fun disableUserLocation() {
    if (!state.value.userLocationEnabled) return
    setUserLocationEnabled(false)
  }

  private suspend fun observeUserLocation() {
    userLocationEnabled.collectLatest { enabled ->
      if (!enabled) {
        _state.update {
          it.copy(
            userLocation = null,
            userLocationAddress = LocationAddressState.Loaded(""),
          )
        }
        updateActiveLocation()
        return@collectLatest
      }
      locationProvider.locationUpdates().collectLatest(::onUserLocationUpdate)
    }
  }

  private suspend fun onUserLocationUpdate(location: GeoLocation) {
    _state.update { it.copy(userLocation = location) }
    updateActiveLocation()

    val previousAddress =
      (_state.value.userLocationAddress as? LocationAddressState.Loaded)?.address.orEmpty()
    _state.update { it.copy(userLocationAddress = LocationAddressState.Loading(previousAddress)) }

    delay(USER_LOCATION_ADDRESS_DELAY)

    try {
      val address = addressRepository.getAddress(location.latitude, location.longitude).orEmpty()
      _state.update { it.copy(userLocationAddress = LocationAddressState.Loaded(address)) }
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      reportError(ex.toRequestError())
      _state.update {
        it.copy(userLocationAddress = LocationAddressState.Loaded(previousAddress))
      }
    }
  }

  private fun activate(category: PlaceCategory) {
    activeCategories += category
    putCategory(category, CategoryPlacesState.Loading)

    fetchJobs.remove(category)?.cancel()
    fetchJobs[category] = scope.launch {
      delay(CATEGORY_TOGGLE_DEBOUNCE)
      fetchCategory(category)
    }
  }

  private fun deactivate(category: PlaceCategory) {
    activeCategories -= category
    fetchJobs.remove(category)?.cancel()
    removeCategory(category)
  }

  private suspend fun fetchCategory(category: PlaceCategory) {
    if (!activeCategories.contains(category)) return

    val location = state.value.activeLocation ?: return

    val radiusMeters = state.value.searchRadius.meters.toFloat()

    try {
      val fetched =
        withTimeout(REQUEST_TIMEOUT) {
          placesRepository.fetchPlaces(
            category = category,
            latitude = location.latitude,
            longitude = location.longitude,
            radiusMeters = radiusMeters,
          )
        }
      putCategory(
        category = category,
        state = CategoryPlacesState.Loaded(fetched.sortedBy { location.distanceTo(it.location) }),
      )
    } catch (ex: TimeoutCancellationException) {
      failCategory(category, RequestError.IO)
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      failCategory(category, ex.toRequestError())
    }
  }

  private fun failCategory(category: PlaceCategory, error: RequestError) {
    activeCategories -= category
    fetchJobs.remove(category)
    removeCategory(category)
    reportError(error)
  }

  private fun refreshActiveCategories() {
    if (activeCategories.isEmpty()) {
      clearPlaces()
      return
    }

    fetchJobs.values.toList().forEach(Job::cancel)
    fetchJobs.clear()
    updatePlaces { activeCategories.associateWith { CategoryPlacesState.Loading } }

    if (state.value.activeLocation == null) return

    activeCategories.toList().forEach(::refetchCategory)
  }

  private fun refetchCategory(category: PlaceCategory) {
    fetchJobs.remove(category)?.cancel()
    fetchJobs[category] = scope.launch { fetchCategory(category) }
  }

  private fun putCategory(category: PlaceCategory, state: CategoryPlacesState) {
    updatePlaces { it + (category to state) }
  }

  private fun removeCategory(category: PlaceCategory) {
    updatePlaces { it - category }
  }

  private fun clearPlaces() {
    fetchJobs.values.toList().forEach(Job::cancel)
    fetchJobs.clear()
    updatePlaces { emptyMap() }
  }

  private fun updatePlaces(
    transform: (Map<PlaceCategory, CategoryPlacesState>) -> Map<PlaceCategory, CategoryPlacesState>,
  ) {
    _state.update { current ->
      val places = transform(current.places)
      current.copy(
        places = places,
        allPlaces =
          places.values
            .filterIsInstance<CategoryPlacesState.Loaded>()
            .flatMap(CategoryPlacesState.Loaded::places),
      )
    }
  }

  private fun updateCustomLocation(location: GeoLocation?) {
    if (state.value.customLocation == location) return
    _state.update { it.copy(customLocation = location) }
    updateActiveLocation()
  }

  private fun updateActiveLocation() {
    val next =
      if (state.value.userLocationEnabled) state.value.userLocation else state.value.customLocation
    val previous = state.value.activeLocation
    if (next == previous) return

    _state.update { it.copy(activeLocation = next) }
    if (next == null || previous == null || !next.hasSameCoordinates(previous)) {
      refreshActiveCategories()
    }
  }

  private fun searchCustomLocation(query: String) {
    customLocationSearchJob?.cancel()
    val trimmed = query.trim()

    when {
      trimmed.isEmpty() ->
        _state.update { it.copy(customLocationSearchResults = CustomLocationSearchState.Idle) }
      trimmed.length < MIN_CUSTOM_LOCATION_QUERY_LENGTH ->
        _state.update {
          it.copy(customLocationSearchResults = CustomLocationSearchState.QueryTooShort)
        }
      else -> {
        _state.update { it.copy(customLocationSearchResults = CustomLocationSearchState.Loading) }
        customLocationSearchJob = scope.launch {
          delay(CUSTOM_LOCATION_SEARCH_DEBOUNCE)
          try {
            val results =
              addressRepository.search(query = trimmed, limit = CUSTOM_LOCATION_SEARCH_LIMIT)
            _state.update {
              it.copy(customLocationSearchResults = CustomLocationSearchState.Loaded(results))
            }
          } catch (ex: CancellationException) {
            throw ex
          } catch (ex: Exception) {
            reportError(ex.toRequestError())
            _state.update {
              it.copy(customLocationSearchResults = CustomLocationSearchState.Loaded(emptyList()))
            }
          }
        }
      }
    }
  }

  private fun reportError(error: RequestError) {
    errorClearJob?.cancel()
    _state.update { it.copy(error = error) }
    errorClearJob = scope.launch {
      delay(ERROR_AUTO_CLEAR)
      _state.update { it.copy(error = null) }
    }
  }

  private fun persist(block: suspend () -> Unit) {
    scope.launch { writePreferences(block) }
  }

  private suspend fun writePreferences(block: suspend () -> Unit) {
    try {
      block()
    } catch (ex: CancellationException) {
      throw ex
    } catch (ex: Exception) {
      reportError(ex.toRequestError())
    }
  }

  private fun GeoLocation.hasSameCoordinates(other: GeoLocation): Boolean =
    latitude == other.latitude && longitude == other.longitude

  private companion object {
    val CATEGORY_TOGGLE_DEBOUNCE: Duration = 1.seconds
    val REQUEST_TIMEOUT: Duration = 35.seconds
    val ERROR_AUTO_CLEAR: Duration = 4.seconds
    val USER_LOCATION_ADDRESS_DELAY: Duration = 1.seconds
    val CUSTOM_LOCATION_SEARCH_DEBOUNCE: Duration = 1.seconds
    val MAP_POSITION_SAVE_DEBOUNCE: Duration = 1.seconds
    const val MIN_CUSTOM_LOCATION_QUERY_LENGTH = 3
    const val CUSTOM_LOCATION_SEARCH_LIMIT = 100
  }
}
