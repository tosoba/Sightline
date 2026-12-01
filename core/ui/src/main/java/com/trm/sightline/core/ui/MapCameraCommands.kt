package com.trm.sightline.core.ui

import androidx.compose.foundation.layout.PaddingValues
import com.trm.sightline.core.domain.map.MapCameraCommand
import org.maplibre.compose.camera.CameraFit
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.map.MapState
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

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
      is MapCameraCommand.CenterOn ->
        animateCamera(
          CameraUpdate(
            center =
              Position(
                longitude = command.location.longitude,
                latitude = command.location.latitude,
              ),
            zoom = maxOf(cameraPosition.zoom, command.minZoom),
            bearing = cameraPosition.bearing,
            pitch = cameraPosition.pitch,
            padding = padding.toCameraPadding(),
          ),
        )
    }
  }
}
