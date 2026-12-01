package com.trm.sightline.core.ar.view

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.os.Bundle
import android.os.Parcelable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.annotation.MainThread
import com.trm.sightline.core.ar.math.ScreenRotation
import com.trm.sightline.core.ar.orientation.Orientation
import com.trm.sightline.core.ar.orientation.pitchWithinLimit
import com.trm.sightline.core.ar.scene.ArSceneInput
import com.trm.sightline.core.ar.scene.ArScenePlace
import com.trm.sightline.core.ar.util.bottomSheetHeightPx
import com.trm.sightline.core.ar.util.cameraPreviewVerticalPaddingPx
import com.trm.sightline.core.ar.util.dpToPx
import com.trm.sightline.core.ar.util.isCompactHeight
import com.trm.sightline.core.ar.util.navigationBarsBottomInsetPx
import com.trm.sightline.core.ar.util.statusBarTopInsetPx
import com.trm.sightline.core.model.GeoLocation
import com.trm.sightline.core.model.Place
import com.trm.sightline.core.ui.sideSheetWidthDp
import kotlinx.parcelize.Parcelize

class ARView : View {
  var povLocation: GeoLocation? = null
    @MainThread
    set(value) {
      field = value
      invalidate()
    }

  var places: List<Place> = emptyList()
    @MainThread
    set(value) {
      field = value
      invalidate()
    }

  var orientation: Orientation? = null
    @MainThread
    set(value) {
      field = value
      invalidate()
    }

  var screenRotation: ScreenRotation = ScreenRotation.ROTATION_0
    @MainThread
    set(value) {
      field = value
      invalidate()
    }

  var disabled: Boolean = false
    @MainThread
    set(value) {
      field = value
      invalidate()
    }

  var onTouch: (() -> Unit)? = null
    @MainThread set

  val markerRenderer: ARMarkerRenderer = ARMarkerRenderer(context)

  constructor(context: Context) : super(context) {
    init()
  }

  constructor(context: Context, attrs: AttributeSet?) : super(context, attrs) {
    init()
  }

  constructor(
    context: Context,
    attrs: AttributeSet?,
    defStyle: Int,
  ) : super(context, attrs, defStyle) {
    init()
  }

  private fun init() {
    markerRenderer.onSceneChanged = ::invalidate
  }

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    markerRenderer.draw(sceneInput(canvas), canvas)
  }

  private fun sceneInput(canvas: Canvas): ArSceneInput {
    val compactHeight = context.isCompactHeight
    val topInset = context.statusBarTopInsetPx
    val usableWidth =
      canvas.width - if (compactHeight) context.dpToPx(sideSheetWidthDp.toFloat()) else 0f
    val usableHeight =
      canvas.height -
        topInset -
        context.cameraPreviewVerticalPaddingPx -
        if (compactHeight) context.navigationBarsBottomInsetPx else context.bottomSheetHeightPx

    return ArSceneInput(
      viewportWidthPx = canvas.width,
      viewportHeightPx = canvas.height,
      usableWidth = usableWidth.coerceAtLeast(0f),
      usableHeight = usableHeight.coerceAtLeast(0f),
      topInset = topInset,
      screenRotation = screenRotation,
      povLocation = povLocation,
      places = visiblePlaces(),
      rotationMatrix = null,
      orientation = orientation,
      previouslyVisibleIds = emptySet(),
      isObscured = disabled,
    )
  }

  private fun visiblePlaces(): List<ArScenePlace> {
    val location = povLocation ?: return emptyList()
    val distances = places.map { place -> place to place.location.distanceTo(location) }
    val farthest = distances.maxOfOrNull { it.second }?.toDouble() ?: DEFAULT_MAX_RANGE_METERS
    val maxRange = farthest * RANGE_MARGIN_MULTIPLIER
    return distances.filter { it.second < maxRange }.map { ArScenePlace(it.first) }
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (orientation?.pitchWithinLimit == false) return super.onTouchEvent(event)

    if (event.action == MotionEvent.ACTION_DOWN) onTouch?.invoke()
    return super.onTouchEvent(event)
  }

  override fun onSaveInstanceState(): Parcelable =
    SavedState(super.onSaveInstanceState(), markerRenderer.onSaveInstanceState())

  override fun onRestoreInstanceState(state: Parcelable?) {
    val savedState = state as? SavedState
    super.onRestoreInstanceState(savedState?.superSavedState ?: state)
    markerRenderer.onRestoreInstanceState(savedState?.rendererBundle)
  }

  @Parcelize
  internal class SavedState(val superSavedState: Parcelable?, val rendererBundle: Bundle?) :
    BaseSavedState(superSavedState), Parcelable

  companion object {
    private const val DEFAULT_MAX_RANGE_METERS = 1_000.0
    private const val RANGE_MARGIN_MULTIPLIER = 1.1
  }
}
