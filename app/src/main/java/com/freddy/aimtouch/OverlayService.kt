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
    
    @Volatile var graphicsView: GraphicsView? = null
    private var menuView: MenuView? = null
    private var selectionView: View? = null
    
    private val handler = Handler(Looper.getMainLooper())

    private var screenW = 1080
    private var screenH = 1920
    private var density = 1

    private var lastProcess = 0L
    private var lastTap = 0L

    @Volatile var enabled = false
    @Volatile var fovRadius = 180f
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

        graphicsView = GraphicsView(this)
        val lpGraphics = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try { wm.addView(graphicsView, lpGraphics) } catch (_: Throwable) {}

        menuView = MenuView(this, screenW, screenH)
        val lpMenu = WindowManager.LayoutParams(
            (320 * density).toInt(),
            (380 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        lpMenu.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        lpMenu.x = (50 * density).toInt()
        lpMenu.y = (150 * density).toInt()
        try { wm.addView(menuView, lpMenu) } catch (_: Throwable) {}
    }

    fun startSelection() {
        if (selectionView != null) return
        val sv = object : View(this) {
            var sx = 0f; var sy = 0f; var ex = 0f; var ey = 0f
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sx = e.x; sy = e.y; ex = e.x; ey = e.y
                        invalidate(); return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        ex = e.x; ey = e.y
                        invalidate(); return true
                    }
                    MotionEvent.ACTION_UP -> {
                        zone[0] = min(sx, ex)
                        zone[1] = min(sy, ey)
                        zone[2] = max(sx, ex)
                        zone[3] = max(sy, ey)
                        if (zone[2] - zone[0] > 50 && zone[3] - zone[1] > 50) {
                            zoneActive = true
                        }
                        stopSelection()
                        graphicsView?.invalidate()
                        menuView?.invalidate()
                        return true
                    }
                }
                return false
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                paint.color = 0xFFFFAA33.toInt()
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4f * density
                canvas.drawRect(min(sx, ex), min(sy, ey), max(sx, ex), max(sy, ey), paint)
                paint.style = Paint.Style.FILL
                paint.textSize = 14f * density * resources.displayMetrics.scaledDensity
                canvas.drawText("KÉO ĐỂ CHỌN TOUCH ZONE", 20f, 60f * density, paint)
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        try { wm.addView(sv, lp) } catch (_: Throwable) {}
        selectionView = sv
    }

    fun stopSelection() {
        selectionView?.let {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            try { wm.removeView(it) } catch (_: Throwable) {}
            selectionView = null
        }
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
        if (!enabled || selectionView != null) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProcess < 60) return
        lastProcess = now

        val d = detector ?: return
        val plane = img.planes[0]
        val bmp = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(plane.buffer)

        val boxes = d.detect(bmp)
        if (boxes.isEmpty()) return

        // Lấy tâm màn hình thực tế từ frame (hỗ trợ cả xoay dọc/ngang)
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
        try { graphicsView?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { menuView?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { selectionView?.let { wm.removeView(it) } } catch (_: Throwable) {}
        try { virtualDisplay.release() } catch (_: Throwable) {}
        try { imageReader.close() } catch (_: Throwable) {}
        try { projection.stop() } catch (_: Throwable) {}
        super.onDestroy()
    }

    inner class GraphicsView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // Dùng chiều rộng/cao hiện tại của View để vẽ chính xác khi xoay ngang
            val cx = width / 2f
            val cy = height / 2f

            if (enabled) {
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF55BB88.toInt()
                paint.strokeWidth = 3f * density
                canvas.drawCircle(cx, cy, fovRadius, paint)
                paint.style = Paint.Style.FILL
            }
            if (zoneActive) {
                paint.style = Paint.Style.STROKE
                paint.color = 0xFFFFAA33.toInt()
                paint.strokeWidth = 2f * density
                canvas.drawRect(zone[0], zone[1], zone[2], zone[3], paint)
                paint.style = Paint.Style.FILL
            }
        }
    }
}
