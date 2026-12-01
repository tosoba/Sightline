package com.trm.sightline.core.data.photon

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable internal data class FeatureCollection(val features: List<Feature> = emptyList())

@Serializable
internal data class Feature(
  val properties: JsonObject = JsonObject(emptyMap()),
  val geometry: Geometry? = null,
)

@Serializable internal data class Geometry(val type: String, val coordinates: JsonElement? = null)
