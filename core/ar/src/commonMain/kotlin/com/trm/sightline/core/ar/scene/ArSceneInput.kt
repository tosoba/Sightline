package com.trm.sightline.core.ar.scene

import com.trm.sightline.core.ar.math.ScreenRotation
import com.trm.sightline.core.ar.orientation.Orientation
import com.trm.sightline.core.ar.orientation.RotationMatrix
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.Place

/**
 * A candidate Place for one frame. [altitudeOffsetMeters] exists only so synthetic feeds can nudge
 * demo markers off the horizon; domain Places keep their true altitude and pass the default `0.0`.
 */
data class ArScenePlace(val place: Place, val altitudeOffsetMeters: Double = 0.0)

/** Everything the AR scene needs to evaluate one frame. */
data class ArSceneInput(
  val viewportWidthPx: Int,
  val viewportHeightPx: Int,
  val usableWidth: Float,
  val usableHeight: Float,
  val topInset: Float,
  val screenRotation: ScreenRotation,
  val povLocation: GeoLocation?,
  val places: List<ArScenePlace>,
  val rotationMatrix: RotationMatrix? = null,
  val orientation: Orientation? = null,
  val previouslyVisibleIds: Set<String> = emptySet(),
  val isObscured: Boolean = false,
)
