package com.trm.sightline.core.ar.util

import android.app.Activity
import android.content.Context
import android.graphics.RectF
import android.os.Build
import android.util.Size
import android.util.TypedValue
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.view.WindowInsetsCompat
import com.trm.sightline.core.ar.math.ScreenRotation
import com.trm.sightline.core.ui.collapsedBottomSheetContentHeightDp
import com.trm.sightline.core.ui.collapsedBottomSheetDragHandleHeightDp
import com.trm.sightline.core.ui.sideSheetWidthDp

val Context.phoneRotation: Int
  get() =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      display.rotation
    } else {
      @Suppress("DEPRECATION") getSystemService(WindowManager::class.java).defaultDisplay?.rotation
    } ?: Surface.ROTATION_0

val Context.screenRotation: ScreenRotation
  get() =
    when (phoneRotation) {
      Surface.ROTATION_0 -> ScreenRotation.ROTATION_0
      Surface.ROTATION_90 -> ScreenRotation.ROTATION_90
      Surface.ROTATION_180 -> ScreenRotation.ROTATION_180
      Surface.ROTATION_270 -> ScreenRotation.ROTATION_270
      else -> throw IllegalStateException()
    }

internal val Context.cameraPreviewVerticalPaddingPx: Float
  get() = dpToPx(16f)

internal val Context.bottomSheetHeightPx: Float
  get() {
    val heightDp = collapsedBottomSheetContentHeightDp + collapsedBottomSheetDragHandleHeightDp
    return dpToPx(heightDp.toFloat()) + navigationBarsBottomInsetPx
  }

internal val Context.navigationBarsBottomInsetPx: Float
  get() = rootWindowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom.toFloat()

internal val Context.statusBarTopInsetPx: Float
  get() = rootWindowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top.toFloat()

internal val Context.rootWindowInsets: WindowInsetsCompat
  get() {
    val insets = (this as Activity).window.decorView.rootWindowInsets
    return if (insets != null) {
      WindowInsetsCompat.toWindowInsetsCompat(insets)
    } else {
      WindowInsetsCompat.CONSUMED
    }
  }

internal val Context.isCompactHeight: Boolean
  get() = resources.displayMetrics.run { heightPixels / density < 480f }

internal fun Context.markerClipRight(canvasWidthPx: Int): Float =
  if (isCompactHeight) {
    canvasWidthPx - dpToPx(sideSheetWidthDp.toFloat())
  } else {
    canvasWidthPx.toFloat()
  }

fun Context.dpToPx(value: Float): Float =
  TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)

fun Context.spToPx(value: Float): Float =
  TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

val Context.sideSheetRectF: RectF
  get() {
    val screenSize = getScreenSize()
    return RectF(
      screenSize.width - dpToPx(sideSheetWidthDp.toFloat()),
      0f,
      screenSize.width.toFloat(),
      screenSize.height.toFloat(),
    )
  }

fun Context.getScreenSize(
  includeLeftInset: Boolean = true,
  includeTopInset: Boolean = true,
  includeRightInset: Boolean = true,
  includeBottomInset: Boolean = true,
): Size =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
    val metrics = getSystemService(WindowManager::class.java).currentWindowMetrics
    val insets =
      metrics.windowInsets.getInsetsIgnoringVisibility(
        WindowInsets.Type.navigationBars() or WindowInsets.Type.statusBars(),
      )
    val bounds = metrics.bounds
    var width = bounds.width()
    if (!includeRightInset) width -= insets.right
    if (!includeLeftInset) width -= insets.left
    var height = bounds.height()
    if (!includeTopInset) height -= insets.top
    if (!includeBottomInset) height -= insets.bottom
    Size(width, height)
  } else {
    val displayMetrics = resources.displayMetrics
    Size(displayMetrics.widthPixels, displayMetrics.heightPixels)
  }
