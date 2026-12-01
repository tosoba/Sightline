package com.trm.sightline.core.ar.scene

import com.trm.sightline.core.ar.layout.MarkerLayoutCalculator
import com.trm.sightline.core.ar.layout.MarkerLayoutConfig
import com.trm.sightline.core.ar.layout.MarkerPageWindow
import com.trm.sightline.core.ar.layout.MarkerSlotSession
import com.trm.sightline.core.ar.math.MarkerProjection
import com.trm.sightline.core.ar.math.MarkerSlotTarget
import com.trm.sightline.core.ar.math.markerRect
import com.trm.sightline.core.ar.orientation.ArOrientationTracker
import com.trm.sightline.core.ar.orientation.Orientation
import com.trm.sightline.core.ar.orientation.RotationMatrix
import com.trm.sightline.core.ar.orientation.pitchWithinLimit
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.Place

/**
 * Stateful owner of the AR Marker frame pipeline: orientation filtering, pitch gating, adaptive
 * layout, Marker Slot assignment and page state, 3D-to-2D projection, vertical slot placement,
 * viewport clipping, distance sorting and the sliding page window.
 *
 * Main-thread confined: [ArOrientationTracker], [MarkerSlotSession] and [MarkerProjection] keep
 * mutable scratch state, so drive one session from a single thread only.
 */
class ArSceneSession(
  private val layoutConfig: MarkerLayoutConfig,
  private val cornerRadiusPx: Float,
  private val maxVisiblePages: Int = 3,
) {
  private val tracker = ArOrientationTracker()
  private val slotSession = MarkerSlotSession()
  private val projection = MarkerProjection()

  private var orientation: Orientation? = null
  private var lastVisibleIds: Set<String> = emptySet()

  fun updateRotationMatrix(matrix: RotationMatrix): Orientation {
    val next = tracker.update(matrix)
    orientation = next
    return next
  }

  /** Selects [page] clamped into the pager; returns whether the current page changed. */
  fun selectPage(page: Int): Boolean = slotSession.selectPage(page)

  fun evaluate(input: ArSceneInput): ArSceneFrame {
    val explicitOrientation = input.orientation
    if (explicitOrientation != null) {
      orientation = explicitOrientation
    } else if (input.rotationMatrix != null) {
      orientation = tracker.update(input.rotationMatrix)
    }

    if (input.previouslyVisibleIds.isNotEmpty()) lastVisibleIds = input.previouslyVisibleIds

    val layout =
      MarkerLayoutCalculator.calculate(
        config = layoutConfig,
        usableWidth = input.usableWidth,
        usableHeight = input.usableHeight,
        topInset = input.topInset,
      )
    val currentOrientation = orientation
    val pitchOutOfRange = currentOrientation?.let { !it.pitchWithinLimit } ?: false

    fun snapshot(placements: List<ArScenePlacement>) =
      ArSceneFrame(
        orientation = currentOrientation,
        pitchOutOfRange = pitchOutOfRange,
        layout = layout,
        currentPage = slotSession.currentPage,
        totalPages = slotSession.totalPages,
        pageWindow =
          MarkerPageWindow.compute(
            currentPage = slotSession.currentPage,
            totalPages = slotSession.totalPages,
            maxVisiblePages = maxVisiblePages,
          ),
        placements = placements,
      )

    val location = input.povLocation
    if (
      location == null ||
        currentOrientation == null ||
        input.viewportWidthPx <= 0 ||
        input.viewportHeightPx <= 0
    ) {
      return snapshot(emptyList())
    }

    val resolved = input.places.map { it.resolve(location) }
    val update =
      slotSession.update(
        povLocation = location,
        targets = resolved.map { MarkerSlotTarget(it.place.id, it.location, it.distance) },
        geometry = layout,
        screenRotation = input.screenRotation,
        canvasWidth = input.viewportWidthPx,
        canvasHeight = input.viewportHeightPx,
        previouslyVisibleIds = lastVisibleIds,
      )

    if (pitchOutOfRange || input.isObscured) {
      return snapshot(emptyList())
    }

    projection.updateViewport(input.viewportWidthPx, input.viewportHeightPx)
    projection.updateCamera(location, currentOrientation, input.screenRotation)

    val halfHeight = layout.markerHeight / 2f
    val viewportHeight = input.viewportHeightPx.toFloat()
    val placements =
      resolved
        .mapNotNull { candidate ->
          val slot = update.slots[candidate.place.id] ?: return@mapNotNull null
          if (slot.page != update.currentPage) return@mapNotNull null
          val projected = projection.project(candidate.location)
          if (!projected.isInFront || !projected.isDrawn) return@mapNotNull null
          val top = slot.y - halfHeight
          val bottom = slot.y + halfHeight
          if (bottom <= 0f || top >= viewportHeight) return@mapNotNull null
          val rect =
            markerRect(
              centerX = projected.screenX,
              centerY = projected.screenY,
              widthPx = layout.markerWidth,
              heightPx = layout.markerHeight,
              cornerRadiusPx = cornerRadiusPx,
            )
          ArScenePlacement(
            id = candidate.place.id,
            name = candidate.place.name,
            category = candidate.place.category,
            distanceMeters = candidate.distance,
            left = rect.left,
            top = top,
            right = rect.right,
            bottom = bottom,
            cornerRadiusPx = cornerRadiusPx,
          )
        }
        .sortedBy { it.distanceMeters }

    lastVisibleIds = placements.map { it.id }.toSet()
    return snapshot(placements)
  }

  private class Candidate(val place: Place, val location: GeoLocation, val distance: Float)

  private fun ArScenePlace.resolve(povLocation: GeoLocation): Candidate {
    val location = place.location.withAltitude(povLocation.altitude + altitudeOffsetMeters)
    return Candidate(place, location, location.distanceTo(povLocation))
  }
}
