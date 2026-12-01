package com.trm.sightline.core.ar.orientation

import kotlin.math.PI

data class Orientation(val pitch: Float = 0f, val roll: Float = 0f, val azimuth: Float = 0f)

val Orientation.pitchWithinLimit: Boolean
  get() = pitch in -PITCH_LIMIT_RADIANS..PITCH_LIMIT_RADIANS

private const val PITCH_LIMIT_RADIANS = PI / 4
