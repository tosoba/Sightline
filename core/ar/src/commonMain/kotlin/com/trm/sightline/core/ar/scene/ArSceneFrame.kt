package com.trm.sightline.core.ar.scene

import com.trm.sightline.core.ar.layout.MarkerLayoutGeometry
import com.trm.sightline.core.ar.orientation.Orientation
import com.trm.sightline.core.model.PlaceCategory

/**
 * One AR Marker card ready to render, in screen pixels. Horizontal bounds come from the 3D
 * projection; the vertical centre is the assigned Marker Slot, so [top] and [bottom] are symmetric
 * about the slot rather than the projected screen y.
 */
data class ArScenePlacement(
  val id: String,
  val name: String,
  val category: PlaceCategory,
  val distanceMeters: Float,
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val cornerRadiusPx: Float,
)

/** Immutable snapshot of one evaluated AR frame. */
data class ArSceneFrame(
  val orientation: Orientation?,
  val pitchOutOfRange: Boolean,
  val layout: MarkerLayoutGeometry,
  val currentPage: Int,
  val totalPages: Int,
  val pageWindow: List<Int>,
  val placements: List<ArScenePlacement>,
)
