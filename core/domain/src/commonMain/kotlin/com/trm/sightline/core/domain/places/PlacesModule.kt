package com.trm.sightline.core.domain.places

import com.trm.sightline.core.common.location.LocationProvider
import com.trm.sightline.core.domain.AddressRepository
import com.trm.sightline.core.domain.PlacesRepository
import com.trm.sightline.core.domain.UserPreferencesRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@ContributesTo(AppScope::class)
@BindingContainer
object PlacesModule {
  @Provides
  @SingleIn(AppScope::class)
  fun providePlacesCoordinator(
    placesRepository: PlacesRepository,
    addressRepository: AddressRepository,
    userPreferencesRepository: UserPreferencesRepository,
    locationProvider: LocationProvider,
  ): PlacesCoordinator =
    PlacesCoordinator(
      placesRepository = placesRepository,
      addressRepository = addressRepository,
      userPreferencesRepository = userPreferencesRepository,
      locationProvider = locationProvider,
      scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )
}
