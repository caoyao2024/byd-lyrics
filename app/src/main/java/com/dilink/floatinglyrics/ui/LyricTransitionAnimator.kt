package com.dilink.floatinglyrics.ui

import android.util.TypedValue
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import com.dilink.floatinglyrics.data.LyricsConfig

/**
 * Lightweight, 60fps hardware-accelerated lyric transition effects for BYD DiLink.
 * Supports 6 curated styles:
 * - EFFECT_FADE: gentle fade-in
 * - EFFECT_SLIDE_UP: Apple Music / NetEase vertical roll-up
 * - EFFECT_SCALE_POP: QQ Music elastic focus pop
 * - EFFECT_GLIDE_HORIZONTAL: Kugou / cockpit horizontal glide
 * - EFFECT_FLIP_3D: 3D perspective X-axis flip-in
 * - EFFECT_SPRING_DROP: top-down elastic spring drop
 */
object LyricTransitionAnimator {

    private val decelerate = DecelerateInterpolator(1.6f)
    private val overshoot = OvershootInterpolator(1.15f)

    fun cancel(view: TextView) {
        view.animate().cancel()
    }

    fun applyPrimaryTransition(
        view: TextView,
        newText: String,
        effect: Int,
        animateNow: Boolean = true
    ) {
        cancel(view)
        if (!animateNow || newText.isEmpty()) {
            resetTransforms(view)
            view.text = newText
            return
        }

        val dm = view.resources.displayMetrics
        fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)

        when (effect) {
            LyricsConfig.EFFECT_FADE -> {
                resetTransforms(view)
                view.alpha = 0.20f
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(decelerate)
                    .start()
            }

            LyricsConfig.EFFECT_SLIDE_UP -> {
                resetTransforms(view)
                view.alpha = 0.15f
                view.translationY = dp(14f)
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .setInterpolator(decelerate)
                    .start()
            }

            LyricsConfig.EFFECT_SCALE_POP -> {
                resetTransforms(view)
                view.alpha = 0.25f
                view.scaleX = 0.90f
                view.scaleY = 0.90f
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(280L)
                    .setInterpolator(overshoot)
                    .start()
            }

            LyricsConfig.EFFECT_GLIDE_HORIZONTAL -> {
                resetTransforms(view)
                view.alpha = 0.15f
                view.translationX = dp(24f)
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(260L)
                    .setInterpolator(decelerate)
                    .start()
            }

            LyricsConfig.EFFECT_FLIP_3D -> {
                resetTransforms(view)
                view.cameraDistance = 12_000f * dm.density
                view.alpha = 0.15f
                view.rotationX = 68f
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .rotationX(0f)
                    .setDuration(320L)
                    .setInterpolator(decelerate)
                    .start()
            }

            LyricsConfig.EFFECT_SPRING_DROP -> {
                resetTransforms(view)
                view.alpha = 0.15f
                view.translationY = -dp(16f)
                view.scaleX = 1.06f
                view.scaleY = 1.06f
                view.text = newText
                view.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(300L)
                    .setInterpolator(overshoot)
                    .start()
            }

            else -> {
                resetTransforms(view)
                view.text = newText
            }
        }
    }

    fun applyUpcomingTransition(
        view: TextView,
        newText: String,
        effect: Int,
        hadPrevious: Boolean
    ) {
        cancel(view)
        if (!hadPrevious) {
            resetTransforms(view)
            view.text = newText
            return
        }

        val dm = view.resources.displayMetrics
        fun dp(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)

        resetTransforms(view)
        view.text = newText
        when (effect) {
            LyricsConfig.EFFECT_SLIDE_UP -> {
                view.alpha = 0.25f
                view.translationY = dp(8f)
                view.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(decelerate).start()
            }
            LyricsConfig.EFFECT_GLIDE_HORIZONTAL -> {
                view.alpha = 0.25f
                view.translationX = dp(12f)
                view.animate().alpha(1f).translationX(0f).setDuration(220L).setInterpolator(decelerate).start()
            }
            LyricsConfig.EFFECT_SPRING_DROP -> {
                view.alpha = 0.25f
                view.translationY = -dp(8f)
                view.animate().alpha(1f).translationY(0f).setDuration(220L).setInterpolator(decelerate).start()
            }
            LyricsConfig.EFFECT_FLIP_3D -> {
                view.cameraDistance = 12_000f * dm.density
                view.alpha = 0.25f
                view.rotationX = 42f
                view.animate().alpha(1f).rotationX(0f).setDuration(240L).setInterpolator(decelerate).start()
            }
            else -> {
                view.alpha = 0.30f
                view.animate().alpha(1f).setDuration(200L).setInterpolator(decelerate).start()
            }
        }
    }

    private fun resetTransforms(view: TextView) {
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
        view.scaleX = 1f
        view.scaleY = 1f
        view.rotationX = 0f
    }

    fun effectLabel(effect: Int): String = when (effect) {
        LyricsConfig.EFFECT_FLIP_3D -> "3D 翻转"
        LyricsConfig.EFFECT_FADE -> "柔和淡入"
        LyricsConfig.EFFECT_SLIDE_UP -> "上滑滚屏"
        LyricsConfig.EFFECT_SCALE_POP -> "弹性聚焦"
        LyricsConfig.EFFECT_GLIDE_HORIZONTAL -> "流光侧滑"
        LyricsConfig.EFFECT_SPRING_DROP -> "轻盈落入"
        else -> "上滑滚屏"
    }
}
