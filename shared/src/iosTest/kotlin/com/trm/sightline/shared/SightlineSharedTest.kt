package com.trm.sightline.shared

import kotlin.test.Test
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SightlineSharedTest {
  @Test
  fun exposesASingleGraphBackedPlacesCoordinator() = runTest {
    val shared = SightlineShared.create()

    assertSame(shared.placesCoordinator, shared.placesCoordinator)
    assertTrue(shared.placesCoordinator.state.value.allPlaces.isEmpty())

    shared.resetPreferencesForTesting()
  }
}
