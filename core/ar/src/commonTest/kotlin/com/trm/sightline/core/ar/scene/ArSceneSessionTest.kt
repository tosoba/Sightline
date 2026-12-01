package com.trm.sightline.core.ar.scene

import com.trm.sightline.core.ar.layout.MarkerLayoutConfig
import com.trm.sightline.core.ar.layout.MarkerSizingMode
import com.trm.sightline.core.ar.math.ScreenRotation
import com.trm.sightline.core.ar.orientation.Orientation
import com.trm.sightline.core.ar.orientation.RotationMatrix
import com.trm.sightline.core.ar.orientation.pitchedDownFacing
import com.trm.sightline.core.ar.orientation.rolledFacing
import com.trm.sightline.core.ar.orientation.uprightFacing
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.Place
import com.trm.sightline.core.model.PlaceCategory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Seam: the stateful [ArSceneSession] that folds orientation, layout, slot assignment, projection,
 * clipping, sorting and pagination into one frame. These exercise the pipeline through its public
 * frame snapshot; they say nothing about the platform renderers that consume the placements.
 */
class ArSceneSessionTest {
  private val camera = GeoLocation(latitude = 52.52, longitude = 13.405, altitude = 34.0)

  // usableWidth 800, usableHeight 1000, topInset 50 -> divisor 2, width 200, rows 7, height 100,
  // baseY 110, verticalSpacing 40.
  private val config =
    MarkerLayoutConfig(
      minMarkerHeight = 100f,
      maxMarkerHeight = 100f,
      minMarkerWidth = 200f,
      maxMarkerWidth = 200f,
      targetMarkerWidth = 200f,
      minWidthDivisor = 2,
      maxWidthDivisor = 2,
      minRows = 1,
      maxRows = 8,
      verticalSpacing = 40f,
      overlapGuardFraction = 0.5f,
      topPadding = 10f,
      sizingMode = MarkerSizingMode.FitRows,
    )

  // One row per page: usableHeight 250 -> rows 1, height 100, baseY 110.
  private val pagedConfig = config.copy(maxRows = 1)

  private val responsiveConfig =
    MarkerLayoutConfig(
      minMarkerHeight = 100f,
      maxMarkerHeight = 400f,
      minMarkerWidth = 100f,
      maxMarkerWidth = 400f,
      targetMarkerWidth = 160f,
      minWidthDivisor = 1,
      maxWidthDivisor = 4,
      minRows = 1,
      maxRows = 8,
      verticalSpacing = 20f,
      overlapGuardFraction = 0.5f,
      topPadding = 10f,
      sizingMode = MarkerSizingMode.FitRows,
    )

  private fun scene(
    config: MarkerLayoutConfig = this.config,
    maxVisiblePages: Int = 3,
  ): ArSceneSession =
    ArSceneSession(config, cornerRadiusPx = 16f, maxVisiblePages = maxVisiblePages)

  private fun place(id: String, bearingDegrees: Double, meters: Double): Place {
    val bearing = bearingDegrees * PI / 180.0
    return Place(
      id = id,
      name = id,
      latitude = camera.latitude + cos(bearing) * meters / METERS_PER_DEGREE,
      longitude = camera.longitude + sin(bearing) * meters / METERS_PER_DEGREE,
      category = PlaceCategory.SightsLandmarks,
    )
  }

  private fun north(meters: Double): GeoLocation =
    GeoLocation(
      latitude = camera.latitude + meters / METERS_PER_DEGREE,
      longitude = camera.longitude,
      altitude = camera.altitude,
    )

  private fun input(
    places: List<ArScenePlace>,
    povLocation: GeoLocation? = camera,
    rotationMatrix: RotationMatrix? = null,
    orientation: Orientation? = null,
    previouslyVisibleIds: Set<String> = emptySet(),
    screenRotation: ScreenRotation = ScreenRotation.ROTATION_0,
    isObscured: Boolean = false,
    viewportWidthPx: Int = 1080,
    viewportHeightPx: Int = 1000,
    usableWidth: Float = 800f,
    usableHeight: Float = 1000f,
    topInset: Float = 50f,
  ): ArSceneInput =
    ArSceneInput(
      viewportWidthPx = viewportWidthPx,
      viewportHeightPx = viewportHeightPx,
      usableWidth = usableWidth,
      usableHeight = usableHeight,
      topInset = topInset,
      screenRotation = screenRotation,
      povLocation = povLocation,
      places = places,
      rotationMatrix = rotationMatrix,
      orientation = orientation,
      previouslyVisibleIds = previouslyVisibleIds,
      isObscured = isObscured,
    )

  @Test
  fun `a place dead ahead lands in the first slot with the computed layout`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            rotationMatrix = uprightFacing(0.0),
          ),
        )

    assertEquals(200f, frame.layout.markerWidth)
    assertEquals(100f, frame.layout.markerHeight)
    assertEquals(7, frame.layout.rows)
    assertEquals(2, frame.layout.divisor)
    assertEquals(110f, frame.layout.baseY)
    assertEquals(0, frame.currentPage)
    assertEquals(1, frame.totalPages)
    assertEquals(listOf(0), frame.pageWindow)

    val placement = frame.placements.single()
    assertEquals("ahead", placement.id)
    assertEquals(60f, placement.top)
    assertEquals(160f, placement.bottom)
    assertEquals(200f, placement.right - placement.left)
    assertEquals(16f, placement.cornerRadiusPx)
    assertNotNull(frame.orientation)
  }

  @Test
  fun `overlapping bearings stack into rows ordered by distance`() {
    val near = ArScenePlace(place("near", 0.0, 100.0))
    val far = ArScenePlace(place("far", 0.0, 200.0))

    val frame =
      scene().evaluate(input(places = listOf(far, near), rotationMatrix = uprightFacing(0.0)))

    val byId = frame.placements.associateBy { it.id }
    assertEquals(2, frame.placements.size)
    assertEquals(60f, byId.getValue("near").top)
    assertEquals(200f, byId.getValue("far").top)
  }

  @Test
  fun `placements are sorted by ascending distance`() {
    val near = ArScenePlace(place("near", -8.0, 60.0))
    val far = ArScenePlace(place("far", 8.0, 160.0))

    val frame =
      scene().evaluate(input(places = listOf(far, near), rotationMatrix = uprightFacing(0.0)))

    assertEquals(listOf("near", "far"), frame.placements.map { it.id })
    assertTrue(frame.placements[0].distanceMeters < frame.placements[1].distanceMeters)
  }

  @Test
  fun `pitching beyond the shared limit suppresses placements but keeps layout and pages`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            rotationMatrix = pitchedDownFacing(0.0, 50.0 * PI / 180.0),
          ),
        )

    assertTrue(frame.pitchOutOfRange)
    assertTrue(frame.placements.isEmpty())
    assertEquals(200f, frame.layout.markerWidth)
    assertEquals(1, frame.totalPages)
  }

  @Test
  fun `pitching within the shared limit keeps placements`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            rotationMatrix = pitchedDownFacing(0.0, 30.0 * PI / 180.0),
          ),
        )

    assertFalse(frame.pitchOutOfRange)
    assertEquals(1, frame.placements.size)
  }

  @Test
  fun `an obscured viewport suppresses placements`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            rotationMatrix = uprightFacing(0.0),
            isObscured = true,
          ),
        )

    assertTrue(frame.placements.isEmpty())
  }

  @Test
  fun `no active location suppresses placements but keeps layout`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            povLocation = null,
            rotationMatrix = uprightFacing(0.0),
          ),
        )

    assertTrue(frame.placements.isEmpty())
    assertEquals(200f, frame.layout.markerWidth)
  }

  @Test
  fun `no orientation suppresses placements and reports no pitch violation`() {
    val frame = scene().evaluate(input(places = listOf(ArScenePlace(place("ahead", 0.0, 100.0)))))

    assertTrue(frame.placements.isEmpty())
    assertFalse(frame.pitchOutOfRange)
  }

  @Test
  fun `a place behind the camera is not placed`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("behind", 180.0, 100.0))),
            rotationMatrix = uprightFacing(0.0),
          ),
        )

    assertTrue(frame.placements.isEmpty())
  }

  @Test
  fun `a slot pushed below the viewport is clipped`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            rotationMatrix = uprightFacing(0.0),
            viewportHeightPx = 100,
            usableHeight = 100f,
            topInset = 100f,
          ),
        )

    assertTrue(frame.placements.isEmpty())
  }

  @Test
  fun `an explicit orientation drives the frame without a rotation matrix`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            orientation = Orientation(azimuth = 0f),
          ),
        )

    assertNotNull(frame.orientation)
    assertEquals(0f, frame.orientation.azimuth)
    assertFalse(frame.pitchOutOfRange)
    assertEquals(1, frame.placements.size)
  }

  @Test
  fun `an explicit orientation beyond the shared pitch limit suppresses placements`() {
    val frame =
      scene()
        .evaluate(
          input(
            places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
            orientation = Orientation(pitch = (50.0 * PI / 180.0).toFloat()),
          ),
        )

    assertTrue(frame.pitchOutOfRange)
    assertTrue(frame.placements.isEmpty())
  }

  @Test
  fun `an explicit orientation replaces the stored rotation matrix pose`() {
    val session = scene()
    session.updateRotationMatrix(uprightFacing(PI / 2))

    val frame =
      session.evaluate(
        input(
          places = listOf(ArScenePlace(place("ahead", 0.0, 100.0))),
          orientation = Orientation(azimuth = 0f),
        ),
      )

    assertEquals(0f, frame.orientation?.azimuth)
  }

  @Test
  fun `resizing the viewport between frames recomputes the card layout`() {
    val session = scene(config = responsiveConfig)
    session.updateRotationMatrix(uprightFacing(0.0))
    val places = listOf(ArScenePlace(place("ahead", 0.0, 100.0)))

    val portrait =
      session.evaluate(
        input(
          places = places,
          viewportWidthPx = 400,
          viewportHeightPx = 800,
          usableWidth = 400f,
          usableHeight = 800f,
          topInset = 0f,
        ),
      )
    val landscape =
      session.evaluate(
        input(
          places = places,
          viewportWidthPx = 900,
          viewportHeightPx = 300,
          usableWidth = 900f,
          usableHeight = 300f,
          topInset = 0f,
        ),
      )

    assertEquals(6, portrait.layout.rows)
    assertEquals(2, landscape.layout.rows)
    assertNotEquals(portrait.layout.markerWidth, landscape.layout.markerWidth)
    assertNotEquals(portrait.layout.markerHeight, landscape.layout.markerHeight)
    assertEquals(1, portrait.placements.size)
    assertEquals(1, landscape.placements.size)
  }

  @Test
  fun `restoring previously visible ids follows their page on the first frame`() {
    val frame =
      scene(config = pagedConfig).let { session ->
        session.updateRotationMatrix(uprightFacing(0.0))
        session.evaluate(pagedInput(pages = 3, previouslyVisibleIds = setOf("p3")))
      }

    assertEquals(2, frame.currentPage)
    assertEquals(listOf("p3"), frame.placements.map { it.id })
  }

  @Test
  fun `updateRotationMatrix stores the pose used by later frames`() {
    val session = scene()

    val orientation = session.updateRotationMatrix(uprightFacing(PI / 2))
    assertEquals(PI / 2, orientation.azimuth.toDouble(), ANGLE_TOLERANCE)

    val frame = session.evaluate(input(places = listOf(ArScenePlace(place("ahead", 0.0, 100.0)))))
    assertNotNull(frame.orientation)
    assertEquals(orientation.azimuth, frame.orientation.azimuth, ANGLE_TOLERANCE_F)
  }

  @Test
  fun `changing the active location beyond ten meters follows the previously visible page`() {
    val session = scene(config = pagedConfig)
    session.updateRotationMatrix(uprightFacing(0.0))
    val first = session.evaluate(pagedInput())
    assertEquals(0, first.currentPage)
    assertEquals(3, first.totalPages)

    session.selectPage(1)
    val moved = session.evaluate(pagedInput(povLocation = north(11.0)))

    assertEquals(0, moved.currentPage)
  }

  @Test
  fun `moving the active location under ten meters reuses the selected page`() {
    val session = scene(config = pagedConfig)
    session.updateRotationMatrix(uprightFacing(0.0))
    session.evaluate(pagedInput())
    session.selectPage(1)

    val moved = session.evaluate(pagedInput(povLocation = north(9.0)))

    assertEquals(1, moved.currentPage)
  }

  @Test
  fun `changing the screen rotation follows the previously visible page`() {
    val session = scene(config = pagedConfig)
    session.updateRotationMatrix(uprightFacing(0.0))
    session.evaluate(pagedInput())
    session.selectPage(1)

    val rotated = session.evaluate(pagedInput(screenRotation = ScreenRotation.ROTATION_90))

    assertEquals(0, rotated.currentPage)
  }

  @Test
  fun `the page window slides across the current page`() {
    val session = scene(config = pagedConfig)
    session.updateRotationMatrix(uprightFacing(0.0))
    val first = session.evaluate(pagedInput(pages = 5))
    assertEquals(5, first.totalPages)
    assertEquals(listOf(0, 1, 2), first.pageWindow)

    session.selectPage(3)
    val third = session.evaluate(pagedInput(pages = 5))
    assertEquals(3, third.currentPage)
    assertEquals(listOf(2, 3, 4), third.pageWindow)
  }

  @Test
  fun `live places default to a zero altitude offset`() {
    val base = place("ahead", 0.0, 100.0)
    val defaulted = scene()
    val explicit = scene()
    defaulted.updateRotationMatrix(rolledFacing(0.0, 0.3))
    explicit.updateRotationMatrix(rolledFacing(0.0, 0.3))

    val a = defaulted.evaluate(input(places = listOf(ArScenePlace(base)))).placements.single()
    val b = explicit.evaluate(input(places = listOf(ArScenePlace(base, 0.0)))).placements.single()

    assertEquals(a.left, b.left)
    assertEquals(a.top, b.top)
  }

  @Test
  fun `a synthetic altitude offset moves the projected marker horizontally`() {
    val session = scene()
    session.updateRotationMatrix(rolledFacing(0.0, 0.3))
    val base = place("ahead", 0.0, 100.0)

    val ground =
      session.evaluate(input(places = listOf(ArScenePlace(base, 0.0)))).placements.single()
    val raised =
      session.evaluate(input(places = listOf(ArScenePlace(base, 25.0)))).placements.single()

    assertTrue(abs(ground.left - raised.left) > 1f)
  }

  private fun pagedInput(
    pages: Int = 3,
    povLocation: GeoLocation = camera,
    screenRotation: ScreenRotation = ScreenRotation.ROTATION_0,
    previouslyVisibleIds: Set<String> = emptySet(),
  ): ArSceneInput =
    input(
      places =
        (1..pages).map { index -> ArScenePlace(place("p$index", 0.0, 100.0 + index * 50.0)) },
      povLocation = povLocation,
      screenRotation = screenRotation,
      previouslyVisibleIds = previouslyVisibleIds,
      viewportHeightPx = 300,
      usableHeight = 250f,
    )

  private companion object {
    private const val METERS_PER_DEGREE = 111_111.0
    private const val ANGLE_TOLERANCE = 1e-4
    private const val ANGLE_TOLERANCE_F = 1e-4f
  }
}
