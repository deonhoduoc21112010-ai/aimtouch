package com.freddy.aimtouch

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

class MenuView(
    ctx: Context,
    private val sw: Int,
    private val sh: Int
) : View(ctx) {

    private val titleH = 42f * density
    private val pad = 12f * density
    private var menuW = 320f * density
    private var menuH = 320f * density

    private var menuX = 60f * density
    private var menuY = 160f * density
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragMenuX = 0f
    private var dragMenuY = 0f

    private var minimized = false
    private var selecting = false
    private var selStartX = 0f
    private var selStartY = 0f
    private var selEndX = 0f
    private var selEndY = 0f

    private val density: Float
        get() = resources.displayMetrics.density

    private val svc: OverlayService?
        get() = OverlayService.instance

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 14f * resources.displayMetrics.scaledDensity
    }

    private data class Hit(val x: Float, val y: Float, val w: Float, val h: Float)
    private val buttons = ArrayList<Hit>()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = svc ?: return

        if (s.enabled) {
            paint.style = Paint.Style.STROKE
            paint.color = 0xFF55BB88.toInt()
            paint.strokeWidth = 2f * density
            canvas.drawCircle(sw / 2f, sh / 2f, s.fovRadius, paint)
            paint.style = Paint.Style.FILL
        }

        if (s.zoneActive) {
            paint.style = Paint.Style.STROKE
            paint.color = 0xFFFFAA33.toInt()
            paint.strokeWidth = 2f * density
            canvas.drawRect(s.zone[0], s.zone[1], s.zone[2], s.zone[3], paint)
            paint.style = Paint.Style.FILL
        }

        if (selecting) {
            paint.color = 0xFFFFAA33.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f * density
            val x1 = min(selStartX, selEndX)
            val y1 = min(selStartY, selEndY)
            val x2 = maxOf(selStartX, selEndX)
            val y2 = maxOf(selStartY, selEndY)
            canvas.drawRect(x1, y1, x2, y2, paint)
            paint.style = Paint.Style.FILL
            canvas.drawText("KÉO ĐỂ CHỌN TOUCH ZONE", 20f, 60f, textPaint)
            return
        }

        if (minimized) {
            drawRectBg(canvas, menuX, menuY, 160f * density, titleH, 0xFF1A1A1A.toInt())
            canvas.drawText("AIM TOUCH ▸", menuX + 12f * density,
                menuY + titleH / 2 + 5f * density, textPaint)
            return
        }

        drawRectBg(canvas, menuX, menuY, menuW, menuH, 0xFF141414.toInt())
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF3A3A3A.toInt()
        paint.strokeWidth = 1f
        canvas.drawRect(menuX, menuY, menuX + menuW, menuY + menuH, paint)
        paint.style = Paint.Style.FILL

        drawRectBg(canvas, menuX, menuY, menuW, titleH, 0xFF1F1F1F.toInt())
        paint.color = 0xFF55BB88.toInt()
        canvas.drawRect(menuX, menuY + titleH - 1, menuX + menuW, menuY + titleH, paint)
        canvas.drawText("AIM TOUCH", menuX + 12f * density,
            menuY + titleH / 2 + 6f * density, textPaint)
        canvas.drawText("—", menuX + menuW - 54f * density,
            menuY + titleH / 2 + 6f * density, textPaint)
        canvas.drawText("✕", menuX + menuW - 28f * density,
            menuY + titleH / 2 + 6f * density, textPaint)

        rebuildLayout()

        drawBtn(canvas, buttons[0], if (s.enabled) "AIM TOUCH: ON" else "AIM TOUCH: OFF", s.enabled)
        drawSlider(canvas, buttons[1].x, buttons[1].y, menuW - pad * 2,
            "Aim circle", s.fovRadius, 40f, 500f)
        drawSlider(canvas, buttons[2].x, buttons[2].y, menuW - pad * 2,
            "Strength", s.strength, 0.1f, 1f)

        drawBtn(canvas, buttons[3], if (selecting) "DRAWING..." else "SET TOUCH ZONE", selecting)
        val zlabel = if (s.zoneActive)
            "ZONE: ${(s.zone[2] - s.zone[0]).toInt()}x${(s.zone[3] - s.zone[1]).toInt()}"
        else "ZONE: off"
        drawBtn(canvas, buttons[4], zlabel, s.zoneActive)
        drawBtn(canvas, buttons[5],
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
        val bx = menuX + pad
        var by = menuY + titleH + pad
        val bw = menuW - pad * 2
        val bh = 34f * density
        val gap = 8f * density

        buttons.add(Hit(bx, by, bw, bh)); by += bh + gap + 4f * density
        buttons.add(Hit(bx, by, bw, 34f * density)); by += 34f * density
        buttons.add(Hit(bx, by, bw, 34f * density)); by += 34f * density + 4f * density
        buttons.add(Hit(bx, by, bw, bh)); by += bh + gap
        buttons.add(Hit(bx, by, bw, bh)); by += bh + gap
        buttons.add(Hit(bx, by, bw, bh))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = svc ?: return false
        val x = e.x; val y = e.y

        // Nếu đang chọn vùng thì nhận toàn bộ sự kiện
        if (selecting) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    selStartX = x; selStartY = y
                    selEndX = x;   selEndY = y
                    invalidate(); return true
                }
                MotionEvent.ACTION_MOVE -> {
                    selEndX = x; selEndY = y; invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val x1 = min(selStartX, selEndX)
                    val y1 = min(selStartY, selEndY)
                    val x2 = maxOf(selStartX, selEndX)
                    val y2 = maxOf(selStartY, selEndY)
                    if ((x2 - x1) > 30f && (y2 - y1) > 30f) {
                        s.zone = floatArrayOf(x1, y1, x2, y2)
                        s.zoneActive = true
                    }
                    selecting = false
                    invalidate(); return true
                }
            }
        }

        // Kiểm tra xem có chạm vào Menu không
        val inMenuX = x >= menuX && x <= menuX + menuW
        val inMenuY = y >= menuY && y <= menuY + menuH
        
        if (minimized) {
            if (!(x in menuX..(menuX + 160f * density) && y in menuY..(menuY + titleH))) {
                return false // Chạm ngoài -> xuyên qua
            }
        } else {
            if (!inMenuX || !inMenuY) {
                return false // Chạm ngoài -> xuyên qua
            }
        }

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (minimized) {
                    if (x in menuX..(menuX + 160f * density) &&
                        y in menuY..(menuY + titleH)) {
                        minimized = false; invalidate()
                    }
                    return true
                }
                if (x in menuX..(menuX + menuW) &&
                    y in menuY..(menuY + titleH)) {
                    if (x >= menuX + menuW - 34f * density) {
                        context.stopService(android.content.Intent(context, OverlayService::class.java))
                        return true
                    }
                    if (x in (menuX + menuW - 64f * density)..(menuX + menuW - 38f * density)) {
                        minimized = true; invalidate(); return true
                    }
                    dragStartX = x; dragStartY = y
                    dragMenuX = menuX; dragMenuY = menuY
                    return true
                }
                if (buttons.size >= 6) {
                    if (hit(buttons[0], x, y)) { s.enabled = !s.enabled; invalidate(); return true }
                    if (hit(buttons[3], x, y)) { selecting = !selecting; invalidate(); return true }
                    if (hit(buttons[4], x, y)) {
                        s.zoneActive = false
                        s.zone = floatArrayOf(0f, 0f, 0f, 0f)
                        invalidate(); return true
                    }
                    if (hit(buttons[5], x, y)) { s.humanize = !s.humanize; invalidate(); return true }
                    if (hit(buttons[1], x, y)) { updateSlider(0, x); return true }
                    if (hit(buttons[2], x, y)) { updateSlider(1, x); return true }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragStartX != 0f || dragStartY != 0f) {
                    menuX = (dragMenuX + (x - dragStartX))
                        .coerceIn(0f, sw - menuW)
                    menuY = (dragMenuY + (y - dragStartY))
                        .coerceIn(0f, sh - menuH)
                    invalidate(); return true
                }
                if (buttons.size >= 6) {
                    if (hit(buttons[1], x, y)) { updateSlider(0, x); return true }
                    if (hit(buttons[2], x, y)) { updateSlider(1, x); return true }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragStartX = 0f; dragStartY = 0f
            }
        }
        return true
    }

    private fun updateSlider(id: Int, px: Float) {
        val s = svc ?: return
        val sliderW = menuW - pad * 2
        val bx = menuX + pad
        val t = ((px - bx) / sliderW).coerceIn(0f, 1f)
        if (id == 0) s.fovRadius = 40f + (500f - 40f) * t
        else s.strength = 0.1f + (1f - 0.1f) * t
        invalidate()
    }

    private fun hit(h: Hit, x: Float, y: Float) =
        x >= h.x && x <= h.x + h.w && y >= h.y && y <= h.y + h.h
}
