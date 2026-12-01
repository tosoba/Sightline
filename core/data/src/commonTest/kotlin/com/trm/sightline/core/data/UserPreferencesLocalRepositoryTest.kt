package com.trm.sightline.core.data

import com.trm.sightline.core.datastore.createUserPreferencesDataStore
import com.trm.sightline.core.model.CustomLocation
import com.trm.sightline.core.model.MapCameraPosition
import com.trm.sightline.core.model.PlaceSearchRadius
import com.trm.sightline.core.model.UserPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class UserPreferencesLocalRepositoryTest {
  @Test
  fun `defaults to a one kilometre radius and a disabled user location with no stored position`() =
    runTest {
      val repository = repository(UserPreferences())

      assertEquals(PlaceSearchRadius.OneKilometer, repository.getSearchRadius().first())
      assertFalse(repository.getUserLocationEnabled().first())
      assertNull(repository.getCustomLocation().first())
      assertNull(repository.getLastMapPosition().first())
    }

  @Test
  fun `getCustomLocation is null when any of the four fields is missing`() = runTest {
    val complete =
      UserPreferences(
        customLocationLatitude = 52.5,
        customLocationLongitude = 13.4,
        customLocationAddress = "Berlin",
        customLocationTimestampMillis = 1_700_000_000_000,
      )

    listOf(
        complete.copy(customLocationLatitude = null),
        complete.copy(customLocationLongitude = null),
        complete.copy(customLocationAddress = null),
        complete.copy(customLocationTimestampMillis = null),
      )
      .forEach { preferences -> assertNull(repository(preferences).getCustomLocation().first()) }

    assertEquals(
      CustomLocation(
        latitude = 52.5,
        longitude = 13.4,
        address = "Berlin",
        timestamp = 1_700_000_000_000,
      ),
      repository(complete).getCustomLocation().first(),
    )
  }

  @Test
  fun `setCustomLocation persists the custom location`() = runTest {
    val repository = repository(UserPreferences())

    repository.setCustomLocation(
      CustomLocation(latitude = 48.85, longitude = 2.29, address = "Paris", timestamp = 0),
    )

    val stored = repository.getCustomLocation().first()
    assertEquals(48.85, stored?.latitude)
    assertEquals(2.29, stored?.longitude)
    assertEquals("Paris", stored?.address)
    assertTrue((stored?.timestamp ?: 0) > 0)
  }

  @Test
  fun `getLastMapPosition is null when any of the five camera fields is missing`() = runTest {
    val complete =
      UserPreferences(
        lastMapLatitude = 52.5,
        lastMapLongitude = 13.4,
        lastMapZoom = 12.5,
        lastMapBearing = 30.0,
        lastMapPitch = 45.0,
      )

    listOf(
        complete.copy(lastMapLatitude = null),
        complete.copy(lastMapLongitude = null),
        complete.copy(lastMapZoom = null),
        complete.copy(lastMapBearing = null),
        complete.copy(lastMapPitch = null),
      )
      .forEach { preferences -> assertNull(repository(preferences).getLastMapPosition().first()) }

    assertEquals(
      MapCameraPosition(
        latitude = 52.5,
        longitude = 13.4,
        zoom = 12.5,
        bearing = 30.0,
        pitch = 45.0,
      ),
      repository(complete).getLastMapPosition().first(),
    )
  }

  @Test
  fun `setLastMapPosition persists the map camera position`() = runTest {
    val repository = repository(UserPreferences())

    repository.setLastMapPosition(
      MapCameraPosition(
        latitude = 48.85,
        longitude = 2.29,
        zoom = 15.0,
        bearing = 10.0,
        pitch = 0.0,
      ),
    )

    assertEquals(
      MapCameraPosition(
        latitude = 48.85,
        longitude = 2.29,
        zoom = 15.0,
        bearing = 10.0,
        pitch = 0.0,
      ),
      repository.getLastMapPosition().first(),
    )
  }

  @Test
  fun `setSearchRadius persists the search radius`() = runTest {
    val repository = repository(UserPreferences())

    repository.setSearchRadius(PlaceSearchRadius.FiveKilometers)

    assertEquals(PlaceSearchRadius.FiveKilometers, repository.getSearchRadius().first())
  }

  @Test
  fun `setUserLocationEnabled persists the user location flag`() = runTest {
    val repository = repository(UserPreferences())

    repository.setUserLocationEnabled(true)
    assertTrue(repository.getUserLocationEnabled().first())

    repository.setUserLocationEnabled(false)
    assertFalse(repository.getUserLocationEnabled().first())
  }

  @Test
  fun `reset restores every preference to its default`() = runTest {
    val repository = repository(UserPreferences())
    repository.setUserLocationEnabled(true)
    repository.setSearchRadius(PlaceSearchRadius.TwoKilometers)
    repository.setCustomLocation(
      CustomLocation(latitude = 48.85, longitude = 2.29, address = "Paris", timestamp = 0),
    )
    repository.setLastMapPosition(
      MapCameraPosition(
        latitude = 48.85,
        longitude = 2.29,
        zoom = 15.0,
        bearing = 10.0,
        pitch = 0.0,
      ),
    )

    repository.reset()

    assertFalse(repository.getUserLocationEnabled().first())
    assertEquals(PlaceSearchRadius.OneKilometer, repository.getSearchRadius().first())
    assertNull(repository.getCustomLocation().first())
    assertNull(repository.getLastMapPosition().first())
  }

  private fun repository(preferences: UserPreferences): UserPreferencesLocalRepository =
    UserPreferencesLocalRepository(
      createUserPreferencesDataStore(InMemoryStorage(preferences)),
    )
}
