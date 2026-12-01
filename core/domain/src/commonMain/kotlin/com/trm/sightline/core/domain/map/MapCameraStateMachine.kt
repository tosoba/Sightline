package com.trm.sightline.core.domain.map

import com.trm.sightline.core.model.GeoBounds
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.MapCameraPosition
import com.trm.sightline.core.model.Place

const val DEFAULT_FOCUS_ZOOM = 15.0

enum class MapCameraPurpose {
  Main,
  Category,
}

sealed interface MapCameraPhase {
  data object AwaitingStyle : MapCameraPhase

  data class Ready(
    val hasRestoredInitialCamera: Boolean,
    val lastFittedPlaces: List<Place>?,
  ) : MapCameraPhase
}

sealed interface MapCameraCommand {
  data class RestoreCamera(val position: MapCameraPosition) : MapCameraCommand

  data class FitBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
  ) : MapCameraCommand

  data class CenterOn(
    val location: GeoLocation,
    val minZoom: Double = DEFAULT_FOCUS_ZOOM,
    val animated: Boolean,
  ) : MapCameraCommand
}

/**
 * Pure camera policy shared by the Android and iOS maps. It queues the saved position, Places and
 * focus requests until the map style is ready, restores the initial camera at most once, and turns
 * Places into commands that never fit a degenerate bounding box.
 */
class MapCameraStateMachine(private val purpose: MapCameraPurpose) {
  private var styleLoaded = false
  private var hasRestoredInitialCamera = false
  private var hasFittedPlaces = false
  private var lastFittedPlaces: List<Place>? = null
  private var currentPlaces: List<Place> = emptyList()
  private var lastMapPosition: MapCameraPosition? = null
  private var pendingFocus: GeoLocation? = null
  private var lastAppliedFocus: GeoLocation? = null

  val phase: MapCameraPhase
    get() =
      if (!styleLoaded) {
        MapCameraPhase.AwaitingStyle
      } else {
        MapCameraPhase.Ready(
          hasRestoredInitialCamera = hasRestoredInitialCamera,
          lastFittedPlaces = lastFittedPlaces,
        )
      }

  val isStyleLoaded: Boolean
    get() = styleLoaded

  val canReportCameraChange: Boolean
    get() =
      purpose == MapCameraPurpose.Main &&
        styleLoaded &&
        (hasRestoredInitialCamera || hasFittedPlaces)

  fun styleWillLoad() {
    styleLoaded = false
  }

  fun styleDidLoad(): List<MapCameraCommand> {
    if (styleLoaded) return emptyList()
    styleLoaded = true

    val commands = mutableListOf<MapCameraCommand>()
    val savedPosition = lastMapPosition
    if (
      purpose == MapCameraPurpose.Main &&
        !hasRestoredInitialCamera &&
        !hasFittedPlaces &&
        savedPosition != null
    ) {
      commands += MapCameraCommand.RestoreCamera(savedPosition)
      hasRestoredInitialCamera = true
      if (currentPlaces.isNotEmpty()) markPlacesFitted(currentPlaces)
    } else if (currentPlaces.isNotEmpty() && lastFittedPlaces != currentPlaces) {
      commands += fitCommand(currentPlaces)
      markPlacesFitted(currentPlaces)
    }

    commands += applyPendingFocus()
    return commands
  }

  fun updateLastMapPosition(position: MapCameraPosition?): List<MapCameraCommand> {
    if (position == null) return emptyList()
    lastMapPosition = position
    if (
      purpose != MapCameraPurpose.Main ||
        !styleLoaded ||
        hasRestoredInitialCamera ||
        hasFittedPlaces
    ) {
      return emptyList()
    }

    hasRestoredInitialCamera = true
    return listOf(MapCameraCommand.RestoreCamera(position))
  }

  fun updatePlaces(places: List<Place>): List<MapCameraCommand> {
    if (places == currentPlaces) return emptyList()
    currentPlaces = places
    if (!styleLoaded) return emptyList()

    if (places.isEmpty()) {
      lastFittedPlaces = null
      return emptyList()
    }

    if (hasRestoredInitialCamera && !hasFittedPlaces) {
      markPlacesFitted(places)
      return emptyList()
    }

    val command = fitCommand(places)
    markPlacesFitted(places)
    return listOf(command)
  }

  fun updateFocus(location: GeoLocation?): List<MapCameraCommand> {
    if (location == null) return emptyList()
    pendingFocus = location
    if (!styleLoaded) return emptyList()
    return applyPendingFocus()
  }

  /**
   * Re-fits [places] on demand, for the map's recenter action, with the same single-Place and
   * co-located guard [updatePlaces] applies.
   */
  fun fitPlaces(places: List<Place>): List<MapCameraCommand> {
    if (places.isEmpty()) return emptyList()
    val command = fitCommand(places)
    markPlacesFitted(places)
    return listOf(command)
  }

  private fun applyPendingFocus(): List<MapCameraCommand> {
    val focus = pendingFocus ?: return emptyList()
    pendingFocus = null
    if (purpose != MapCameraPurpose.Category) return emptyList()

    val applied = lastAppliedFocus
    if (
      applied != null && applied.latitude == focus.latitude && applied.longitude == focus.longitude
    ) {
      return emptyList()
    }

    lastAppliedFocus = focus
    return listOf(MapCameraCommand.CenterOn(focus, animated = true))
  }

  private fun markPlacesFitted(places: List<Place>) {
    hasFittedPlaces = true
    lastFittedPlaces = places
  }

  private fun fitCommand(places: List<Place>): MapCameraCommand {
    val first = places.first()
    val bounds = GeoBounds.paddedAround(places, percentageIncrease = 0.1)
    val isDegenerate =
      bounds == null ||
        (bounds.north - bounds.south < DEGENERATE_SPAN &&
          bounds.east - bounds.west < DEGENERATE_SPAN)

    if (places.size == 1 || bounds == null || isDegenerate) {
      return MapCameraCommand.CenterOn(first.location, animated = false)
    }

    return MapCameraCommand.FitBounds(
      south = bounds.south,
      west = bounds.west,
      north = bounds.north,
      east = bounds.east,
    )
  }

  private companion object {
    const val DEGENERATE_SPAN = 1e-5
  }
}
