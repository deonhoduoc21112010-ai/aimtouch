package com.freddy.aimtouch

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class OverlayService : Service() {

    companion object {
        @Volatile var instance: OverlayService? = null
    }

    private lateinit var projection: MediaProjection
    private lateinit var virtualDisplay: VirtualDisplay
    private lateinit var imageReader: ImageReader
    private var detector: Detector? = null
    private var overlayView: OverlayView? = null
    
    private val handler = Handler(Looper.getMainLooper())

    private var screenW = 1080
    private var screenH = 1920
    private var density = 1

    private var lastProcess = 0L
    private var lastTap = 0L

    @Volatile var enabled = false
    @Volatile var fovRadius = 70f // Thu nhỏ mặc định lại
    @Volatile var strength = 0.6f
    @Volatile var swipeMs = 40L
    @Volatile var cooldown = 80L
    @Volatile var humanize = true
    @Volatile var zoneActive = false
    @Volatile var zone = floatArrayOf(0f, 0f, 0f, 0f)

    override fun onCreate() {
        super.onCreate()
        instance = this
        val dm = resources.displayMetrics
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        density = dm.densityDpi

        try { detector = Detector(this) } catch (_: Throwable) {}

        val wm = getSystemService(WINDOW_SERVICE) as WindowManager

        overlayView = OverlayView(this)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try { wm.addView(overlayView, lp) } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, buildNotification())
        val code = intent?.getIntExtra("resultCode", -1) ?: -1
        val data = intent?.getParcelableExtra<Intent>("data")
        if (code != -1 && data != null) startCapture(code, data)
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val ch = NotificationChannel("aim", "Tool", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(ch)
        return Notification.Builder(this, "aim")
            .setContentTitle("Screen Tool running")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .build()
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mgr.getMediaProjection(resultCode, data)

        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 3)
        virtualDisplay = projection.createVirtualDisplay(
            "Cap", screenW, screenH, density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface, null, handler
        )

        imageReader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            try { process(img) } catch (_: Throwable) {}
            img.close()
        }, handler)
    }

    private fun process(img: Image) {
        if (!enabled || overlayView?.isSelecting == true) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProcess < 60) return
        lastProcess = now

        val d = detector ?: return
        val plane = img.planes[0]
        val bmp = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(plane.buffer)

        val boxes = d.detect(bmp)
        if (boxes.isEmpty()) return

        // Lấy tâm màn hình thực tế từ khung hình (hỗ trợ cả xoay dọc/ngang)
        val cx = img.width / 2f
        val cy = img.height / 2f

        val best = boxes
            .filter { hypot(it.cx - cx, it.cy - cy) <= fovRadius }
            .minByOrNull { hypot(it.cx - cx, it.cy - cy) }
            ?: return

        val aimX = best.cx
        val aimY = best.cy - best.h * 0.30f

        if (!inZone(aimX, aimY)) return

        val nowTap = SystemClock.elapsedRealtime()
        if (nowTap - lastTap < cooldown) return
        lastTap = nowTap

        var dx = (aimX - cx) * strength
        var dy = (aimY - cy) * strength

        if (humanize) {
            dx += (Math.random() - 0.5).toFloat() * 3f
            dy += (Math.random() - 0.5).toFloat() * 3f
        }

        val startX: Float
        val startY: Float
        if (zoneActive) {
            startX = (zone[0] + zone[2]) / 2f
            startY = (zone[1] + zone[3]) / 2f
        } else {
            startX = img.width * 0.75f
            startY = img.height * 0.75f
        }

        var endX = startX + dx
        var endY = startY + dy

        if (zoneActive) {
            endX = endX.coerceIn(zone[0] + 2f, zone[2] - 2f)
            endY = endY.coerceIn(zone[1] + 2f, zone[3] - 2f)
        }

        val svc = TouchAccessibilityService.instance ?: return
        svc.swipe(startX, startY, endX, endY, swipeMs)
    }

    private fun inZone(x: Float, y: Float): Boolean {
        if (!zoneActive) return true
        return x >= zone[0] && x <= zone[2] && y >= zone[1] && y <= zone[3]
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        instance = null
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        try { overlayView?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { virtualDisplay.release() } catch (_: Throwable) {}
        try { imageReader.close() } catch (_: Throwable) {}
        try { projection.stop() } catch (_: Throwable) {}
        super.onDestroy()
    }

    inner class OverlayView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var menuX = 50f * density
        private var menuY = 150f * density
        private val menuW = 320f * density
        private val menuH = 380f * density
        private val titleH = 42f * density
        private val pad = 12f * density

        private var isMinimized = false
        private var isDragging = false
        private var dragStartX = 0f; private var dragStartY = 0f
        private var initX = 0f; private var initY = 0f

        var isSelecting = false
        private var selSX = 0f; private var selSY = 0f; private var selEX = 0f; private var selEY = 0f

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 14f * resources.displayMetrics.scaledDensity
        }

        private data class Hit(val x: Float, val y: Float, val w: Float, val h: Float)
        private val buttons = ArrayList<Hit>()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            // Sử dụng width/height hiện tại của View để tự động cập nhật tâm khi xoay màn hình
            val cx = width / 2f
            val cy = height / 2f

            if (enabled) {
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF55BB88.toInt()
                paint.strokeWidth = 3f * density
                canvas.drawCircle(cx, cy, fovRadius, paint)
                paint.style = Paint.Style.FILL
            }

            if (zoneActive && !isSelecting) {
                paint.style = Paint.Style.STROKE
                paint.color = 0xFFFFAA33.toInt()
                paint.strokeWidth = 3f * density
                canvas.drawRect(zone[0], zone[1], zone[2], zone[3], paint)
                paint.style = Paint.Style.FILL
            }

            if (isSelecting) {
                paint.color = 0xFFFFAA33.toInt()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4f * density
                canvas.drawRect(min(selSX, selEX), min(selSY, selEY), max(selSX, selEX), max(selSY, selEY), paint)
                paint.style = Paint.Style.FILL
                canvas.drawText("KÉO ĐỂ CHỌN TOUCH ZONE", 20f, 60f * density, textPaint)
                return
            }

            if (isMinimized) {
                drawRectBg(canvas, menuX, menuY, 160f * density, titleH, 0xFF1A1A1A.toInt())
                canvas.drawText("AIM TOUCH >", menuX + 12f * density, menuY + titleH / 2 + 5f * density, textPaint)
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
            canvas.drawText("AIM TOUCH", menuX + 12f * density, menuY + titleH / 2 + 6f * density, textPaint)
            canvas.drawText("—", menuX + menuW - 54f * density, menuY + titleH / 2 + 6f * density, textPaint)
            canvas.drawText("✕", menuX + menuW - 28f * density, menuY + titleH / 2 + 6f * density, textPaint)

            rebuildLayout()

            drawBtn(canvas, buttons[0], if (enabled) "AIM TOUCH: ON" else "AIM TOUCH: OFF", enabled)
            // Đã hạ giới hạn Aim circle xuống 20-150 pixel cho nhỏ gọn
            drawSlider(canvas, buttons[1].x, buttons[1].y, menuW - pad * 2, "Aim circle", fovRadius, 20f, 150f)
            drawSlider(canvas, buttons[2].x, buttons[2].y, menuW - pad * 2, "Strength", strength, 0.1f, 1f)

            val zlabel = if (zoneActive) "ZONE: ${(zone[2] - zone[0]).toInt()}x${(zone[3] - zone[1]).toInt()}" else "ZONE: off"
            drawBtn(canvas, buttons[3], zlabel, zoneActive)
            drawBtn(canvas, buttons[4], "Humanize: " + if (humanize) "ON" else "OFF", humanize)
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

        private fun drawSlider(c: Canvas, x: Float, y: Float, w: Float, label: String, value: Float, minV: Float, maxV: Float) {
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
            buttons.add(Hit(bx, by, bw, bh))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = e.x; val y = e.y

            if (isSelecting) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        selSX = x; selSY = y; selEX = x; selEY = y; invalidate(); return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        selEX = x; selEY = y; invalidate(); return true
                    }
                    MotionEvent.ACTION_UP -> {
                        zone[0] = min(selSX, selEX)
                        zone[1] = min(selSY, selEY)
                        zone[2] = max(selSX, selEX)
                        zone[3] = max(selSY, selEY)
                        if (zone[2] - zone[0] > 50 && zone[3] - zone[1] > 50) {
                            zoneActive = true
                        }
                        isSelecting = false
                        invalidate(); return true
                    }
                }
            }

            val inMenu = if (isMinimized) {
                x in menuX..(menuX + 160f * density) && y in menuY..(menuY + titleH)
            } else {
                x in menuX..(menuX + menuW) && y in menuY..(menuY + menuH)
            }

            if (!inMenu) {
                return false 
            }

            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (isMinimized) {
                        isMinimized = false; invalidate(); return true
                    }
                    if (y in menuY..(menuY + titleH)) {
                        if (x >= menuX + menuW - 34f * density) {
                            context.stopService(android.content.Intent(context, OverlayService::class.java))
                            return true
                        }
                        if (x in (menuX + menuW - 64f * density)..(menuX + menuW - 38f * density)) {
                            isMinimized = true; invalidate(); return true
                        }
                        isDragging = true
                        dragStartX = x; dragStartY = y
                        initX = menuX; initY = menuY
                        return true
                    }
                    if (buttons.size >= 5) {
                        if (hit(buttons[0], x, y)) { enabled = !enabled; invalidate(); return true }
                        if (hit(buttons[3], x, y)) {
                            if (zoneActive) {
                                zoneActive = false
                                zone = floatArrayOf(0f, 0f, 0f, 0f)
                            } else {
                                isSelecting = true
                            }
                            invalidate(); return true
                        }
                        if (hit(buttons[4], x, y)) { humanize = !humanize; invalidate(); return true }
                        if (hit(buttons[1], x, y)) { updateSlider(0, x); return true }
                        if (hit(buttons[2], x, y)) { updateSlider(1, x); return true }
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDragging) {
                        menuX = initX + (x - dragStartX)
                        menuY = initY + (y - dragStartY)
                        invalidate(); return true
                    }
                    if (buttons.size >= 5) {
                        if (hit(buttons[1], x, y)) { updateSlider(0, x); return true }
                        if (hit(buttons[2], x, y)) { updateSlider(1, x); return true }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                }
            }
            return true
        }

        private fun updateSlider(id: Int, px: Float) {
            val sliderW = menuW - pad * 2
            val bx = menuX + pad
            val t = ((px - bx) / sliderW).coerceIn(0f, 1f)
            if (id == 0) fovRadius = 20f + (150f - 20f) * t
            else strength = 0.1f + (1f - 0.1f) * t
            invalidate()
        }

        private fun hit(h: Hit, x: Float, y: Float) =
            x >= h.x && x <= h.x + h.w && y >= h.y && y <= h.y + h.h
    }
}
