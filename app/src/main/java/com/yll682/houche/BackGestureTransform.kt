package com.yll682.houche

import androidx.activity.BackEventCompat
import androidx.compose.ui.semantics.SemanticsPropertyKey

internal data class BackGestureTransform(
    val scale: Float = 1f,
    val translationX: Float = 0f,
    val translationY: Float = 0f,
    val cornerRadius: Float = 0f,
    val scrimAlpha: Float = 0f,
    val backgroundScale: Float = 1f,
    val alpha: Float = 1f
)

internal val BackGestureTransformKey = SemanticsPropertyKey<BackGestureTransform>("BackGestureTransform")

internal data class BackGestureSettlement(
    val startProgress: Float,
    val endProgress: Float,
    val from: BackGestureTransform,
    val to: BackGestureTransform
) {
    fun at(progress: Float): BackGestureTransform = interpolateBackGestureTransform(from, to,
        if (startProgress == endProgress) 1f else (progress - startProgress) / (endProgress - startProgress))
}

internal fun predictiveBackTransform(
    progress: Float,
    swipeEdge: Int,
    touchDeltaX: Float? = null,
    touchDeltaY: Float = 0f,
    pageWidth: Float,
    density: Float = 1f,
    cornerRadius: Float = 32f * density
): BackGestureTransform {
    val p = progress.coerceIn(0f, 1f)
    // 零进度不露底图，也不能留下触摸位移或遮罩。
    if (p == 0f) return BackGestureTransform()
    val eased = 1f - (1f - p) * (1f - p)
    val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
    val maxX = minOf(pageWidth * .25f, 96f * density)
    val x = touchDeltaX?.takeIf { it.isFinite() }?.let { (it * direction).coerceIn(0f, maxX) }
        ?: (maxX * eased)
    return BackGestureTransform(
        scale = 1f - .11f * eased,
        translationX = direction * x,
        translationY = (touchDeltaY.takeIf { it.isFinite() } ?: 0f).times(.2f).coerceIn(-64f * density, 64f * density),
        cornerRadius = cornerRadius * eased,
        scrimAlpha = .24f * (1f - eased),
        // 从略放大归位到原尺寸，中心缩放全程盖满，pop 时也不需要切换尺度。
        backgroundScale = 1f + .10f * (1f - eased)
    )
}

internal fun interpolateBackGestureTransform(
    from: BackGestureTransform,
    to: BackGestureTransform,
    fraction: Float
): BackGestureTransform {
    val f = fraction.coerceIn(0f, 1f)
    if (f == 0f) return from
    if (f == 1f) return to
    fun mix(a: Float, b: Float) = a + (b - a) * f
    return BackGestureTransform(
        scale = mix(from.scale, to.scale),
        translationX = mix(from.translationX, to.translationX),
        translationY = mix(from.translationY, to.translationY),
        cornerRadius = mix(from.cornerRadius, to.cornerRadius),
        scrimAlpha = mix(from.scrimAlpha, to.scrimAlpha),
        backgroundScale = mix(from.backgroundScale, to.backgroundScale),
        alpha = mix(from.alpha, to.alpha)
    )
}

internal fun completeBackGestureTransform(
    start: BackGestureTransform,
    fraction: Float,
    swipeEdge: Int,
    pageWidth: Float,
    density: Float = 1f
): BackGestureTransform {
    val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
    return interpolateBackGestureTransform(start, start.copy(
        scale = .84f,
        translationX = direction * (pageWidth + 96f * density),
        translationY = 0f,
        scrimAlpha = 0f,
        backgroundScale = 1f,
        alpha = 0f
    ), fraction)
}
