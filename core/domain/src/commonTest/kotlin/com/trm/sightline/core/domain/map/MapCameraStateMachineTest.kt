package com.trm.sightline.core.domain.map

import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.MapCameraPosition
import com.trm.sightline.core.model.Place
import com.trm.sightline.core.model.PlaceCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapCameraStateMachineTest {
  private val savedCamera =
    MapCameraPosition(latitude = 50.0, longitude = 20.0, zoom = 12.0, bearing = 30.0, pitch = 45.0)

  private fun place(id: String, latitude: Double, longitude: Double): Place =
    Place(
      id = id,
      name = id,
      latitude = latitude,
      longitude = longitude,
      category = PlaceCategory.FoodDrink,
    )

  private fun location(latitude: Double, longitude: Double): GeoLocation =
    GeoLocation(latitude = latitude, longitude = longitude)

  @Test
  fun `queues inputs until the style loads then restores the camera`() {
    val a = place("a", 10.0, 20.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updateLastMapPosition(savedCamera).isEmpty())
    assertTrue(machine.updatePlaces(listOf(a)).isEmpty())
    assertEquals(MapCameraPhase.AwaitingStyle, machine.phase)
    assertFalse(machine.canReportCameraChange)

    assertEquals(listOf(MapCameraCommand.RestoreCamera(savedCamera)), machine.styleDidLoad())
    assertEquals(MapCameraPhase.Ready(true, listOf(a)), machine.phase)
    assertTrue(machine.canReportCameraChange)
  }

  @Test
  fun `a style load without a saved camera fits the places`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 9.0, west = 19.0, north = 31.0, east = 41.0)),
      machine.styleDidLoad(),
    )
    assertEquals(MapCameraPhase.Ready(false, listOf(a, b)), machine.phase)
    assertTrue(machine.canReportCameraChange)
  }

  @Test
  fun `a restored camera with places loaded skips the initial fit`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val c = place("c", 50.0, 60.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updateLastMapPosition(savedCamera).isEmpty())
    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    assertEquals(listOf(MapCameraCommand.RestoreCamera(savedCamera)), machine.styleDidLoad())
    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())

    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 8.0, west = 18.0, north = 52.0, east = 62.0)),
      machine.updatePlaces(listOf(a, b, c)),
    )
  }

  @Test
  fun `a restored camera skips the first places load when places arrive later`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updateLastMapPosition(savedCamera).isEmpty())
    assertEquals(listOf(MapCameraCommand.RestoreCamera(savedCamera)), machine.styleDidLoad())
    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    assertEquals(MapCameraPhase.Ready(true, listOf(a, b)), machine.phase)

    assertEquals(
      listOf(MapCameraCommand.CenterOn(a.location, animated = false)),
      machine.updatePlaces(listOf(a)),
    )
  }

  @Test
  fun `a single place centers at zoom fifteen`() {
    val a = place("a", 10.0, 20.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updatePlaces(listOf(a)).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.CenterOn(a.location, minZoom = 15.0, animated = false)),
      machine.styleDidLoad(),
    )
  }

  @Test
  fun `co-located places center at zoom fifteen`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 10.0, 20.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.CenterOn(a.location, minZoom = 15.0, animated = false)),
      machine.styleDidLoad(),
    )
  }

  @Test
  fun `places sharing a latitude still fit when their longitudes differ`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 10.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 10.0, west = 19.0, north = 10.0, east = 41.0)),
      machine.styleDidLoad(),
    )
  }

  @Test
  fun `category focus centers once per distinct coordinate`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val first = location(10.0, 20.0)
    val second = location(30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Category)

    assertTrue(machine.updatePlaces(listOf(a, b)).isEmpty())
    machine.styleDidLoad()
    assertFalse(machine.canReportCameraChange)

    assertEquals(
      listOf(MapCameraCommand.CenterOn(first, minZoom = 15.0, animated = true)),
      machine.updateFocus(first),
    )
    assertTrue(machine.updateFocus(first).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.CenterOn(second, minZoom = 15.0, animated = true)),
      machine.updateFocus(second),
    )
  }

  @Test
  fun `a queued category focus applies on style load`() {
    val focus = location(10.0, 20.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Category)

    assertTrue(machine.updateFocus(focus).isEmpty())
    assertEquals(
      listOf(MapCameraCommand.CenterOn(focus, minZoom = 15.0, animated = true)),
      machine.styleDidLoad(),
    )
  }

  @Test
  fun `camera reporting requires the main purpose and an established camera`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)

    val unloaded = MapCameraStateMachine(MapCameraPurpose.Main)
    assertFalse(unloaded.canReportCameraChange)

    val fitting = MapCameraStateMachine(MapCameraPurpose.Main)
    fitting.updatePlaces(listOf(a, b))
    assertFalse(fitting.canReportCameraChange)
    fitting.styleDidLoad()
    assertTrue(fitting.canReportCameraChange)

    val restored = MapCameraStateMachine(MapCameraPurpose.Main)
    restored.updateLastMapPosition(savedCamera)
    restored.styleDidLoad()
    assertTrue(restored.canReportCameraChange)

    val category = MapCameraStateMachine(MapCameraPurpose.Category)
    category.updatePlaces(listOf(a, b))
    category.styleDidLoad()
    assertFalse(category.canReportCameraChange)
  }

  @Test
  fun `clearing the places refits when they return`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    machine.updatePlaces(listOf(a, b))
    machine.styleDidLoad()

    assertTrue(machine.updatePlaces(emptyList()).isEmpty())
    assertTrue(machine.canReportCameraChange)
    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 9.0, west = 19.0, north = 31.0, east = 41.0)),
      machine.updatePlaces(listOf(a, b)),
    )
  }

  @Test
  fun `a saved camera arriving after a fit does not snap the camera back`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    machine.updatePlaces(listOf(a, b))
    machine.styleDidLoad()
    assertTrue(machine.updatePlaces(emptyList()).isEmpty())

    assertTrue(machine.updateLastMapPosition(savedCamera).isEmpty())

    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 9.0, west = 19.0, north = 31.0, east = 41.0)),
      machine.updatePlaces(listOf(a, b)),
    )
  }

  @Test
  fun `a style reload keeps the established camera and fitted places`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    machine.updateLastMapPosition(savedCamera)
    machine.updatePlaces(listOf(a, b))
    assertEquals(listOf(MapCameraCommand.RestoreCamera(savedCamera)), machine.styleDidLoad())

    machine.styleWillLoad()
    assertEquals(MapCameraPhase.AwaitingStyle, machine.phase)
    assertTrue(machine.styleDidLoad().isEmpty())
    assertEquals(MapCameraPhase.Ready(true, listOf(a, b)), machine.phase)
  }

  @Test
  fun `refitting on demand guards a single place`() {
    val a = place("a", 10.0, 20.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertEquals(
      listOf(MapCameraCommand.CenterOn(a.location, minZoom = 15.0, animated = false)),
      machine.fitPlaces(listOf(a)),
    )
    assertTrue(machine.fitPlaces(emptyList()).isEmpty())
  }

  @Test
  fun `refitting on demand fits distinct places`() {
    val a = place("a", 10.0, 20.0)
    val b = place("b", 30.0, 40.0)
    val machine = MapCameraStateMachine(MapCameraPurpose.Main)

    assertEquals(
      listOf(MapCameraCommand.FitBounds(south = 9.0, west = 19.0, north = 31.0, east = 41.0)),
      machine.fitPlaces(listOf(a, b)),
    )
  }
}
