package com.freddy.aimtouch

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

class MenuView(
    ctx: Context,
    private val sw: Int,
    private val sh: Int
) : View(ctx) {

    private val density = resources.displayMetrics.density
    private val titleH = 42f * density
    private val pad = 12f * density
    private val menuW = 320f * density
    private val menuH = 380f * density

    private var dragStartX = 0f
    private var dragStartY = 0f
    private var initWinX = 0
    private var initWinY = 0
    private var isDragging = false

    private var minimized = false

    private val svc: OverlayService?
        get() = OverlayService.instance

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * resources.displayMetrics.scaledDensity
    }

    private data class Hit(val x: Float, val y: Float, val w: Float, val h: Float)
    private val buttons = ArrayList<Hit>()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (minimized) (160f * density).toInt() else menuW.toInt()
        val h = if (minimized) titleH.toInt() else menuH.toInt()
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = svc ?: return

        if (minimized) {
            drawRectBg(canvas, 0f, 0f, 160f * density, titleH, 0xFF1A1A1A.toInt())
            canvas.drawText("AIM TOUCH >", 12f * density, titleH / 2 + 5f * density, textPaint)
            return
        }

        // Frame
        drawRectBg(canvas, 0f, 0f, menuW, menuH, 0xFF141414.toInt())
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF3A3A3A.toInt()
        paint.strokeWidth = 1f
        canvas.drawRect(0f, 0f, menuW, menuH, paint)
        paint.style = Paint.Style.FILL

        // Title bar
        drawRectBg(canvas, 0f, 0f, menuW, titleH, 0xFF1F1F1F.toInt())
        paint.color = 0xFF55BB88.toInt()
        canvas.drawRect(0f, titleH - 1, menuW, titleH, paint)
        canvas.drawText("AIM TOUCH", 12f * density, titleH / 2 + 6f * density, textPaint)
        canvas.drawText("—", menuW - 54f * density, titleH / 2 + 6f * density, textPaint)
        canvas.drawText("✕", menuW - 28f * density, titleH / 2 + 6f * density, textPaint)

        rebuildLayout()

        drawBtn(canvas, buttons[0], if (s.enabled) "AIM TOUCH: ON" else "AIM TOUCH: OFF", s.enabled)
        drawSlider(canvas, buttons[1].x, buttons[1].y, menuW - pad * 2,
            "Aim circle", s.fovRadius, 40f, 500f)
        drawSlider(canvas, buttons[2].x, buttons[2].y, menuW - pad * 2,
            "Strength", s.strength, 0.1f, 1f)

        val zlabel = if (s.zoneActive)
            "ZONE: ${(s.zone[2] - s.zone[0]).toInt()}x${(s.zone[3] - s.zone[1]).toInt()}"
        else "ZONE: off"
        drawBtn(canvas, buttons[3], zlabel, s.zoneActive)
        
        drawBtn(canvas, buttons[4],
            "Humanize: " + if (s.humanize) "ON" else "OFF", s.humanize)
    }

    private fun drawRectBg(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        paint.color = color
        c.drawRect(x, y, x + w, y + h, paint)
    }

    private fun drawBtn(c: Canvas, h: Hit, label: String, active: Boolean) {
        paint.color = if (active) 0xFF33AA66.toInt() else 0xFF303030.toInt()
        c.drawRect(h.x, h.y, h.x + h.w, h.y + h.h, paint)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF101010.toInt()
        c.drawRect(h.x, h.y, h.x + h.w, h.y + h.h, paint)
        paint.style = Paint.Style.FILL
        c.drawText(label, h.x + 8f * density, h.y + h.h / 2 + 6f * density, textPaint)
    }

    private fun drawSlider(c: Canvas, x: Float, y: Float, w: Float,
                           label: String, value: Float, minV: Float, maxV: Float) {
        c.drawText("$label: ${"%.2f".format(value)}", x, y, textPaint)
        val ty = y + 18f * density
        paint.color = 0xFF202020.toInt()
        c.drawRect(x, ty, x + w, ty + 6f * density, paint)
        val t = ((value - minV) / (maxV - minV)).coerceIn(0f, 1f)
        paint.color = 0xFF55BB88.toInt()
        c.drawRect(x, ty, x + w * t, ty + 6f * density, paint)
        c.drawCircle(x + w * t, ty + 3f * density, 7f * density, paint)
    }

    private fun rebuildLayout() {
        buttons.clear()
        val bx = pad
        var by = titleH + pad
        val bw = menuW - pad * 2
        val bh = 34f * density
        val gap = 8f * density

        buttons.add(Hit(bx, by, bw, bh)); by += bh + gap + 4f * density
        buttons.add(Hit(bx, by, bw, 34f * density)); by += 34f * density
        buttons.add(Hit(bx, by, bw, 34f * density)); by += 34f * density + 4f * density
        buttons.add(Hit(bx, by, bw, bh)); by += bh + gap
        buttons.add(Hit(bx, by, bw, bh))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = svc ?: return false
        val x = e.x; val y = e.y

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (minimized) {
                    if (x in 0f..(160f * density) && y in 0f..titleH) {
                        minimized = false; requestLayout(); invalidate()
                    }
                    return true
                }
                if (y in 0f..titleH) {
                    if (x >= menuW - 34f * density) {
                        context.stopService(android.content.Intent(context, OverlayService::class.java))
                        return true
                    }
                    if (x in (menuW - 64f * density)..(menuW - 38f * density)) {
                        minimized = true; requestLayout(); invalidate(); return true
                    }
                    // Drag start
                    dragStartX = e.rawX; dragStartY = e.rawY
                    val lp = this.layoutParams as WindowManager.LayoutParams
                    initWinX = lp.x; initWinY = lp.y
                    isDragging = true
                    return true
                }
                if (buttons.size >= 5) {
                    if (hit(buttons[0], x, y)) { s.enabled = !s.enabled; s.graphicsView?.invalidate(); invalidate(); return true }
                    if (hit(buttons[3], x, y)) { 
                        if (s.zoneActive) {
                            s.zoneActive = false
                            s.zone = floatArrayOf(0f, 0f, 0f, 0f)
                            s.graphicsView?.invalidate()
                        } else {
                            s.startSelection()
                        }
                        invalidate(); return true 
                    }
                    if (hit(buttons[4], x, y)) { s.humanize = !s.humanize; invalidate(); return true }
                    if (hit(buttons[1], x, y)) { updateSlider(0, x, s); return true }
                    if (hit(buttons[2], x, y)) { updateSlider(1, x, s); return true }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    val dx = e.rawX - dragStartX
                    val dy = e.rawY - dragStartY
                    try {
                        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                        val lp = this.layoutParams as WindowManager.LayoutParams
                        lp.x = initWinX + dx.toInt()
                        lp.y = initWinY + dy.toInt()
                        wm.updateViewLayout(this, lp)
                    } catch (_: Exception) {}
                    return true
                }
                if (buttons.size >= 5) {
                    if (hit(buttons[1], x, y)) { updateSlider(0, x, s); return true }
                    if (hit(buttons[2], x, y)) { updateSlider(1, x, s); return true }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return true
    }

    private fun updateSlider(id: Int, px: Float, s: OverlayService) {
        val sliderW = menuW - pad * 2
        val bx = pad
        val t = ((px - bx) / sliderW).coerceIn(0f, 1f)
        if (id == 0) {
            s.fovRadius = 40f + (500f - 40f) * t
            s.graphicsView?.invalidate()
        } else {
            s.strength = 0.1f + (1f - 0.1f) * t
        }
        invalidate()
    }

    private fun hit(h: Hit, x: Float, y: Float) =
        x >= h.x && x <= h.x + h.w && y >= h.y && y <= h.y + h.h
}
