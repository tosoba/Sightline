package com.trm.sightline.core.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.snapshotFlow
import com.trm.sightline.core.domain.map.MapCameraCommand
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

suspend fun MapState.awaitStyleReady() {
  snapshotFlow { style.loadState }.filter { it == StyleLoadState.Ready }.first()
}

suspend fun MapState.applyMapCameraCommands(
  commands: List<MapCameraCommand>,
  padding: PaddingValues,
) {
  commands.forEach { command ->
    when (command) {
      is MapCameraCommand.RestoreCamera ->
        animateCamera(
          CameraUpdate(
            center =
              Position(
                longitude = command.position.longitude,
                latitude = command.position.latitude,
              ),
            zoom = command.position.zoom,
            bearing = command.position.bearing,
            pitch = command.position.pitch,
            padding = padding.toCameraPadding(),
          ),
        )
      is MapCameraCommand.FitBounds ->
        animateCameraToBounds(
          boundingBox =
            BoundingBox(
              west = command.west,
              south = command.south,
              east = command.east,
              north = command.north,
            ),
          fit = CameraFit(cameraPadding = padding.toCameraPadding()),
        )
      is MapCameraCommand.CenterOn -> {
        val center =
          Position(
            longitude = command.location.longitude,
            latitude = command.location.latitude,
          )
        if (command.animated) {
          animateCamera(
            CameraUpdate(
              center = center,
              zoom = maxOf(cameraPosition.zoom, command.minZoom),
              bearing = cameraPosition.bearing,
              pitch = cameraPosition.pitch,
              padding = padding.toCameraPadding(),
            ),
          )
        } else {
          setCameraPosition(
            CameraPosition(
              center = center,
              zoom = command.minZoom,
              bearing = cameraPosition.bearing,
              pitch = cameraPosition.pitch,
              padding = padding.toCameraPadding(),
            ),
          )
        }
      }
    }
  }
}
