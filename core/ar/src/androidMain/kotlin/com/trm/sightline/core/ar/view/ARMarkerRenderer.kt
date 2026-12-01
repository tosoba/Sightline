package com.trm.sightline.core.ar.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.VectorDrawable
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.withSave
import com.trm.sightline.core.ar.layout.MarkerLayoutConfig
import com.trm.sightline.core.ar.math.RoundedRectF
import com.trm.sightline.core.ar.scene.ArSceneFrame
import com.trm.sightline.core.ar.scene.ArSceneInput
import com.trm.sightline.core.ar.scene.ArScenePlacement
import com.trm.sightline.core.ar.scene.ArSceneSession
import com.trm.sightline.core.ar.util.bottomSheetHeightPx
import com.trm.sightline.core.ar.util.cameraPreviewVerticalPaddingPx
import com.trm.sightline.core.ar.util.dpToPx
import com.trm.sightline.core.ar.util.drawMultilineText
import com.trm.sightline.core.ar.util.markerClipRight
import com.trm.sightline.core.ar.util.navigationBarsBottomInsetPx
import com.trm.sightline.core.ar.util.spToPx
import com.trm.sightline.core.ar.util.statusBarTopInsetPx
import com.trm.sightline.core.common.util.formatMarkerDistance
import com.trm.sightline.core.model.PlaceCategory
import com.trm.sightline.core.resources.icon
import com.trm.sightline.core.ui.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ARMarkerRenderer(private val context: Context) {
  private val markerPaddingPx: Float = context.dpToPx(MARKER_PADDING_DP)
  private val markerTitleTextSizePx: Float = context.spToPx(MARKER_TITLE_TEXT_SIZE_SP)
  private val markerDistanceTextSizePx: Float = context.spToPx(MARKER_DISTANCE_TEXT_SIZE_SP)
  private val cornerRadiusPx: Float = context.dpToPx(MARKER_RECT_F_CORNER_RADIUS_DP)

  // Minimum height must fit one name line plus the distance line and padding, or the
  // square icon box (marker height minus vertical padding); maxOf picks the tighter bound.
  private val minMarkerHeightPx: Float =
    maxOf(
      markerTitleTextSizePx * LINE_HEIGHT_MULTIPLIER +
        markerDistanceTextSizePx * LINE_HEIGHT_MULTIPLIER +
        markerPaddingPx * 2,
      context.dpToPx(MIN_LEFT_BOX_SIZE_DP) + markerPaddingPx * 2,
    )

  private val layoutConfig =
    MarkerLayoutConfig(
      minMarkerHeight = minMarkerHeightPx,
      maxMarkerHeight =
        maxOf(context.resources.displayMetrics.heightPixels.toFloat(), minMarkerHeightPx),
      minMarkerWidth = 0f,
      maxMarkerWidth = context.resources.displayMetrics.widthPixels.toFloat(),
      targetMarkerWidth = context.dpToPx(TARGET_MARKER_WIDTH_DP),
      minWidthDivisor = MIN_WIDTH_DIVISOR,
      maxWidthDivisor = MAX_WIDTH_DIVISOR,
      minRows = MIN_ROWS,
      maxRows = MAX_ROWS,
      verticalSpacing = MARKER_VERTICAL_SPACING_PX,
      overlapGuardFraction = MARKER_OVERLAP_GUARD_FRACTION,
      topPadding = context.cameraPreviewVerticalPaddingPx,
    )

  private val sceneSession = ArSceneSession(layoutConfig, cornerRadiusPx)

  private val _arSceneFrame = MutableStateFlow<ArSceneFrame?>(null)
  val arSceneFrame: StateFlow<ArSceneFrame?> = _arSceneFrame.asStateFlow()

  private val _drawnMarkerRectFs = MutableStateFlow<List<RoundedRectF>>(emptyList())
  val drawnMarkerRectFs: StateFlow<List<RoundedRectF>> = _drawnMarkerRectFs.asStateFlow()

  private var pendingVisibleIds: Set<String> = emptySet()
  private var lastDrawnMarkerIds: Set<String> = emptySet()

  internal var onSceneChanged: (() -> Unit)? = null

  fun selectPage(page: Int) {
    if (sceneSession.selectPage(page)) onSceneChanged?.invoke()
  }

  internal fun draw(input: ArSceneInput, canvas: Canvas) {
    if (input.isObscured) return

    val restoredVisibleIds = pendingVisibleIds
    pendingVisibleIds = emptySet()
    val frame =
      sceneSession.evaluate(
        if (restoredVisibleIds.isEmpty()) input
        else input.copy(previouslyVisibleIds = restoredVisibleIds)
      )
    _arSceneFrame.value = frame

    val drawnRectFs = mutableListOf<RoundedRectF>()
    val renderedMarkerIds = HashSet<String>()
    val clipRight = context.markerClipRight(canvas.width)
    val canvasRectF = RectF(0f, 0f, clipRight, canvas.height.toFloat())

    frame.placements.forEach { placement ->
      val markerRectF = RectF(placement.left, placement.top, placement.right, placement.bottom)
      if (!RectF.intersects(canvasRectF, markerRectF)) return@forEach

      renderedMarkerIds.add(placement.id)
      canvas.withSave {
        clipRect(0f, 0f, clipRight, canvas.height.toFloat())
        drawRoundRect(markerRectF, cornerRadiusPx, cornerRadiusPx, borderPaint)
        drawMarkerContent(placement, markerRectF)
      }
      drawnRectFs.add(
        RoundedRectF(
          left = markerRectF.left,
          top = markerRectF.top,
          right = markerRectF.right,
          bottom = markerRectF.bottom,
          cornerRadius = cornerRadiusPx,
        ),
      )
    }

    lastDrawnMarkerIds = renderedMarkerIds
    _drawnMarkerRectFs.value = drawnRectFs
  }

  // Per-category drawable cache: each PlaceCategory's vector is inflated once and reused, so
  // per-frame drawing only sets bounds and tint.
  private val iconDrawableCache = HashMap<PlaceCategory, VectorDrawable>()

  private fun iconDrawableFor(category: PlaceCategory): VectorDrawable? =
    iconDrawableCache.getOrPut(category) {
      ResourcesCompat.getDrawable(context.resources, category.icon.drawableResId, context.theme)
        as? VectorDrawable ?: return null
    }

  // ── Paints ─────────────────────────────────────────────────────────────────

  // Primary text: place name
  private val titleTextPaint: TextPaint by
    lazy(LazyThreadSafetyMode.NONE) {
      TextPaint().apply {
        color = Color.WHITE
        style = Paint.Style.FILL
        isAntiAlias = true
        textSize = markerTitleTextSizePx
        textAlign = Paint.Align.LEFT
        typeface =
          try {
            Typeface.create(ResourcesCompat.getFont(context, R.font.inter), Typeface.BOLD)
          } catch (_: Exception) {
            Typeface.DEFAULT_BOLD
          }
        isLinearText = true

        setShadowLayer(2.0f, 3.0f, 3.0f, Color.GRAY)
      }
    }

  // Secondary text: distance, shown below the name line
  private val distanceLabelPaint: TextPaint by
    lazy(LazyThreadSafetyMode.NONE) {
      TextPaint().apply {
        color = Color.WHITE
        alpha = (0.75f * 255).toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
        textSize = markerDistanceTextSizePx
        textAlign = Paint.Align.LEFT
        typeface =
          try {
            ResourcesCompat.getFont(context, R.font.roboto)
          } catch (_: Exception) {
            Typeface.DEFAULT
          }
        isLinearText = true

        setShadowLayer(2.0f, 3.0f, 3.0f, Color.GRAY)
      }
    }

  // Fill for the left icon box, mirrors Material surfaceVariant at ~18 % opacity.
  private val surfaceBackgroundPaint: Paint by
    lazy(LazyThreadSafetyMode.NONE) {
      Paint().apply {
        color = Color.WHITE
        alpha = (0.18f * 255).toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
      }
    }

  // Solid white fill for all icon paths; tint is applied uniformly to match the
  // "onSurface" role used by the Compose icon in PlaceCategoryHeader.
  private val iconPaint: Paint by
    lazy(LazyThreadSafetyMode.NONE) {
      Paint().apply {
        color = Color.WHITE
        alpha = (0.90f * 255).toInt()
        style = Paint.Style.FILL
        isAntiAlias = true
      }
    }

  private val borderPaint: Paint by
    lazy(LazyThreadSafetyMode.NONE) {
      Paint().apply {
        color = Color.WHITE
        alpha = (.1f * 255).toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
        isAntiAlias = true
      }
    }

  // ── Marker content drawing ─────────────────────────────────────────────────

  /**
   * Draws a [PlaceListItem]-style layout:
   * ```
   * ┌──────────────────────────────────────────────┐
   * │  ┌──────────┐  Place Name                    │
   * │  │  [icon]  │  350 m                         │
   * │  └──────────┘                                │
   * └──────────────────────────────────────────────┘
   * ```
   *
   * Left box: category vector drawable icon. Right column: name (up to 2 lines), then distance
   * (shown when vertical space permits).
   */
  private fun Canvas.drawMarkerContent(placement: ArScenePlacement, rectF: RectF) {
    val markerHeightPx = rectF.height()

    // ── Left icon box ──────────────────────────────────────────────────────
    // Square, vertically centred. Size = inner marker height, clamped so the
    // icon stays legible even on the shortest markers.
    val leftBoxSize =
      (markerHeightPx - markerPaddingPx * 2).coerceAtLeast(context.dpToPx(MIN_LEFT_BOX_SIZE_DP))
    val leftBoxLeft = rectF.left + markerPaddingPx
    val leftBoxTop = rectF.centerY() - leftBoxSize / 2f
    val leftBoxRectF =
      RectF(leftBoxLeft, leftBoxTop, leftBoxLeft + leftBoxSize, leftBoxTop + leftBoxSize)

    drawRoundRect(leftBoxRectF, cornerRadiusPx, cornerRadiusPx, surfaceBackgroundPaint)

    // Draw the vector icon for this marker's own category, scaled to ICON_BOX_FILL_FRACTION of
    // the box. Each category's drawable is inflated once and reused.
    val iconDrawable = iconDrawableFor(placement.category)
    if (iconDrawable != null) {
      val iconDisplaySize = leftBoxSize * ICON_BOX_FILL_FRACTION
      val iconScale = iconDisplaySize / ICON_VIEWPORT_SIZE
      val iconLeft = leftBoxRectF.left + (leftBoxSize - iconDisplaySize) / 2f
      val iconTop = leftBoxRectF.top + (leftBoxSize - iconDisplaySize) / 2f
      withSave {
        translate(iconLeft, iconTop)
        scale(iconScale, iconScale)
        iconDrawable.setTint(iconPaint.color)
        iconDrawable.alpha = iconPaint.alpha
        iconDrawable.setBounds(0, 0, ICON_VIEWPORT_SIZE.toInt(), ICON_VIEWPORT_SIZE.toInt())
        iconDrawable.draw(this)
      }
    }

    // ── Right text column ──────────────────────────────────────────────────
    val textLeft = leftBoxRectF.right + markerPaddingPx / 2f
    val textRight = rectF.right - markerPaddingPx
    val textWidth = (textRight - textLeft).coerceAtLeast(0f)
    val textEllipsisWidth = (textWidth - ELLIPSIS_WIDTH_PX).coerceAtLeast(0f)
    val textAreaTop = rectF.top + markerPaddingPx
    val textAreaBottom = rectF.bottom - markerPaddingPx
    val textAreaHeight = textAreaBottom - textAreaTop

    val nameLineH = markerTitleTextSizePx * LINE_HEIGHT_MULTIPLIER
    val distLineH = markerDistanceTextSizePx * LINE_HEIGHT_MULTIPLIER

    val displayName = placement.name

    // Allow 2 name lines if text wraps and the height budget allows it.
    val nameWraps = titleTextPaint.measureText(displayName) > textWidth
    val maxNameLines = if (nameWraps && nameLineH * 2 <= textAreaHeight) 2 else 1
    drawMultilineText(
      text = displayName,
      textPaint = titleTextPaint,
      width = textEllipsisWidth.toInt().coerceAtLeast(1),
      x = textLeft,
      y = textAreaTop,
      ellipsize = TextUtils.TruncateAt.END,
      maxLines = maxNameLines,
    )
    val consumedHeight = nameLineH * maxNameLines

    // Distance is drawn below the name when vertical space remains.
    // NAME_DISTANCE_GAP_DP adds a small breathing gap so the two labels don't feel cramped.
    val nameDistanceGapPx = context.dpToPx(NAME_DISTANCE_GAP_DP)
    if (consumedHeight + nameDistanceGapPx + distLineH <= textAreaHeight) {
      val ellipsized =
        TextUtils.ellipsize(
          formatMarkerDistance(meters = placement.distanceMeters),
          distanceLabelPaint,
          textEllipsisWidth,
          TextUtils.TruncateAt.END,
        )
      // Convert top-of-line to Canvas baseline (fontMetrics.ascent is negative).
      val baseline =
        textAreaTop + consumedHeight + nameDistanceGapPx - distanceLabelPaint.fontMetrics.ascent
      drawText(ellipsized, 0, ellipsized.length, textLeft, baseline, distanceLabelPaint)
    }
  }

  // ── Instance state ──────────────────────────────────────────────────────────

  internal fun onSaveInstanceState(): Bundle =
    Bundle().apply {
      putStringArray(SavedStateKeys.LAST_DRAWN_MARKER_IDS.name, lastDrawnMarkerIds.toTypedArray())
    }

  internal fun onRestoreInstanceState(bundle: Bundle?) {
    pendingVisibleIds =
      bundle?.getStringArray(SavedStateKeys.LAST_DRAWN_MARKER_IDS.name)?.toHashSet() ?: return
  }

  private enum class SavedStateKeys {
    LAST_DRAWN_MARKER_IDS,
  }

  companion object {
    private const val MARKER_VERTICAL_SPACING_PX = 50f
    private const val LINE_HEIGHT_MULTIPLIER = 1.1f

    private const val MIN_ROWS = 1
    private const val MAX_ROWS = 6

    private const val TARGET_MARKER_WIDTH_DP = 160f
    private const val MIN_WIDTH_DIVISOR = 2
    private const val MAX_WIDTH_DIVISOR = 5

    private const val MARKER_OVERLAP_GUARD_FRACTION = 0.5f

    private const val MARKER_PADDING_DP = 12f
    private const val ELLIPSIS_WIDTH_PX = 10f

    // Extra vertical gap inserted between the name block and the distance label.
    // Keeps the two from feeling cramped without pushing distance out of short markers.
    private const val NAME_DISTANCE_GAP_DP = 8f

    private const val MARKER_TITLE_TEXT_SIZE_SP = 14f
    private const val MARKER_DISTANCE_TEXT_SIZE_SP = 12f

    private const val MARKER_RECT_F_CORNER_RADIUS_DP = 16f

    // Left icon box must be at least this tall so the icon is recognizable.
    // Mirrors the 64dp Surface in PlaceListItem, scaled down for the AR context.
    private const val MIN_LEFT_BOX_SIZE_DP = 48f

    // Fraction of the box side that the icon fills, leaving even padding on all sides.
    private const val ICON_BOX_FILL_FRACTION = 0.60f

    // Every shared category vector declares this viewport; bounds are set to it and the canvas
    // applies the display scale.
    private const val ICON_VIEWPORT_SIZE = 24f
  }
}
