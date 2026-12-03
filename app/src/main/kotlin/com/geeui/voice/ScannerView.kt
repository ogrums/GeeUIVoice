/** Petit dessin à l'écran : ondes d'écoute au centre, pulsation pendant l'attente, bouche pendant la parole. */
package com.geeui.voice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Dessin superposé : des ondes partent du centre à l'écoute, l'attente pulse, et la parole fait varier un rayon selon le volume. */
class ScannerView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    constructor(context: Context) : this(context, null)

    private val shades = Array(6) { level ->
        Paint().apply {
            color = when (level) {
                5 -> Color.rgb(255, 48, 36)
                4 -> Color.rgb(214, 34, 26)
                3 -> Color.rgb(150, 20, 16)
                2 -> Color.rgb(96, 12, 10)
                1 -> Color.rgb(56, 6, 5)
                else -> Color.rgb(22, 0, 0)
            }
        }
    }
    private var tick = 0
    private var head = 0
    private var dir = 1
    private var talkRadius = 0
    private var talkDir = 1

    /** Règle l'ouverture dessinée pendant la parole, d'après le volume. */
    private fun talkLevel(i: Int, center: Float): Int {
        val step = (kotlin.math.abs(i - center) - 0.5f).toInt().coerceAtLeast(0)
        if (step > talkRadius) return 0
        return (5 - step).coerceIn(1, 5)
    }

    /** Fait doucement évoluer le dessin de la parole d'une image à l'autre. */
    private fun advanceTalk() {
        tick++
        if (tick % 5 != 0) return
        talkRadius += talkDir
        if (talkRadius >= 4) talkDir = -1
        else if (talkRadius <= 0) talkDir = 1
    }
    /** Calcule une clarté un peu variable, pour que le dessin ne soit pas tout à fait statique. */
    private fun brightness(i: Int): Int {
        val behind = if (dir > 0) head - i else i - head
        return if (behind in 0..4) 5 - behind else 0
    }

    /** Fait avancer l'animation d'une image. */
    private fun advance(n: Int, step: Int) {
        tick++
        if (tick % step != 0) return
        head += dir
        if (dir > 0 && head >= n + 4) {
            dir = -1
            head = n
        } else if (dir < 0 && head <= -5) {
            dir = 1
            head = -1
        }
    }

    /** Dessine l'image actuelle. */
    override fun onDraw(canvas: Canvas) {
        val n = 24
        val gap = 6f
        val w = (width - paddingLeft - paddingRight - gap * (n - 1)) / n
        val top = height * 0.12f
        val h = height * 0.76f
        val level = VoiceHud.level.coerceIn(0f, 1f)
        val center = (n - 1) / 2f
        val comet = VoiceHud.mode != "hear" && VoiceHud.mode != "think" && VoiceHud.mode != "talk"
        for (i in 0 until n) {
            val left = paddingLeft + i * (w + gap)
            val dist = kotlin.math.abs(i - center) / center
            val paint = when (VoiceHud.mode) {
                "hear" -> if (dist <= level) shades[5] else shades[0]
                "think" -> if (tick / 8 % 2 == 0 && dist < 0.35f) shades[3] else shades[0]
                "talk" -> shades[talkLevel(i, center)]
                else -> shades[brightness(i)]
            }
            canvas.drawRoundRect(left, top, left + w, top + h, 8f, 8f, paint)
        }
        if (VoiceHud.mode == "talk") advanceTalk()
        else if (comet) advance(n, 6)
        else tick++
        // Debug-only view: animate at ~12 fps while visible, stop when hidden.
        if (isShown) postInvalidateDelayed(80)
    }
}
