package com.trm.sightline.shared

import com.trm.sightline.core.domain.places.PlacesCoordinator
import dev.zacsweers.metro.createGraphFactory

class SightlineShared internal constructor(private val graph: IosAppGraph) {
  val placesCoordinator: PlacesCoordinator
    get() = graph.placesCoordinator

  /**
   * Restores every shared preference to its default through the real repository. The iOS host calls
   * this only for the `-resetPreferences` UI-test launch argument.
   */
  suspend fun resetPreferencesForTesting() {
    graph.userPreferencesRepository.reset()
  }

  companion object {
    fun create(): SightlineShared {
      val graph = createGraphFactory<IosAppGraph.Factory>().create(userPreferencesDirectory())
      return SightlineShared(graph)
    }
  }
}
