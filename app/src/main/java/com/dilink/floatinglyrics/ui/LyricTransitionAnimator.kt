package com.dilink.floatinglyrics.ui

import android.util.TypedValue
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import com.dilink.floatinglyrics.R
import com.dilink.floatinglyrics.data.LyricsConfig

/**
 * Lightweight, 60fps hardware-accelerated lyric transition effects for BYD DiLink.
 * Supports 6 popular styles:
 * - EFFECT_NONE: instant switch
 * - EFFECT_FADE: gentle fade-in
 * - EFFECT_SLIDE_UP: Apple Music / NetEase vertical roll-up
 * - EFFECT_SCALE_POP: QQ Music elastic focus pop
 * - EFFECT_GLIDE_HORIZONTAL: Kugou / cockpit horizontal glide
 * - EFFECT_TYPEWRITER: viral progressive character reveal
 */
object LyricTransitionAnimator {

    private val decelerate = DecelerateInterpolator(1.6f)
    private val overshoot = OvershootInterpolator(1.15f)

    fun cancel(view: TextView) {
        view.animate().cancel()
        (view.getTag(R.id.tag_typewriter_runnable) as? Runnable)?.let { old ->
            view.removeCallbacks(old)
            view.setTag(R.id.tag_typewriter_runnable, null)
        }
    }

    fun applyPrimaryTransition(
        view: TextView,
        newText: String,
        effect: Int,
        animateNow: Boolean = true
    ) {
        cancel(view)
        if (!animateNow || effect == LyricsConfig.EFFECT_NONE || newText.isEmpty()) {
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

            LyricsConfig.EFFECT_TYPEWRITER -> {
                resetTransforms(view)
                val cpCount = newText.codePointCount(0, newText.length)
                if (cpCount <= 2) {
                    view.text = newText
                    return
                }
                val stepMs = (360L / cpCount).coerceIn(18L, 55L)
                var shownCp = 1
                val runnable = object : Runnable {
                    override fun run() {
                        val endOffset = newText.offsetByCodePoints(0, shownCp.coerceAtMost(cpCount))
                        view.text = newText.substring(0, endOffset)
                        if (shownCp < cpCount) {
                            shownCp++
                            view.postDelayed(this, stepMs)
                        } else {
                            view.setTag(R.id.tag_typewriter_runnable, null)
                        }
                    }
                }
                view.setTag(R.id.tag_typewriter_runnable, runnable)
                runnable.run()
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
        if (!hadPrevious || effect == LyricsConfig.EFFECT_NONE) {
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
    }

    fun effectLabel(effect: Int): String = when (effect) {
        LyricsConfig.EFFECT_NONE -> "无特效"
        LyricsConfig.EFFECT_FADE -> "柔和淡入"
        LyricsConfig.EFFECT_SLIDE_UP -> "上滑滚屏"
        LyricsConfig.EFFECT_SCALE_POP -> "弹性聚焦"
        LyricsConfig.EFFECT_GLIDE_HORIZONTAL -> "流光侧滑"
        LyricsConfig.EFFECT_TYPEWRITER -> "逐字打字机"
        else -> "上滑滚屏"
    }
}
