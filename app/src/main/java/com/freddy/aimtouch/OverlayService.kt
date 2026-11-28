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
import android.view.View
import android.view.WindowManager
import kotlin.math.hypot

class OverlayService : Service() {

    companion object {
        @Volatile var instance: OverlayService? = null
    }

    private lateinit var projection: MediaProjection
    private lateinit var virtualDisplay: VirtualDisplay
    private lateinit var imageReader: ImageReader
    private var detector: Detector? = null
    
    private var graphicsView: GraphicsView? = null
    private var menuView: MenuView? = null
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

        // 1. Lớp phủ vẽ vòng tròn (Xuyên thấu, không chặn chạm)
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

        // 2. Lớp phủ chứa Menu (Chỉ chiếm 1 vùng nhỏ, nhận chạm)
        menuView = MenuView(this, screenW, screenH)
        val lpMenu = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        try { wm.addView(menuView, lpMenu) } catch (_: Throwable) {}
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
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastProcess < 60) return
        lastProcess = now

        val d = detector ?: return
        val plane = img.planes[0]
        val bmp = Bitmap.createBitmap(img.width, img.height, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(plane.buffer)

        val boxes = d.detect(bmp)
        if (boxes.isEmpty()) return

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
        try { virtualDisplay.release() } catch (_: Throwable) {}
        try { imageReader.close() } catch (_: Throwable) {}
        try { projection.stop() } catch (_: Throwable) {}
        super.onDestroy()
    }

    // Lớp vẽ vòng tròn (Không chặn chạm)
    inner class GraphicsView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (enabled) {
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF55BB88.toInt()
                paint.strokeWidth = 2f * density
                canvas.drawCircle(screenW / 2f, screenH / 2f, fovRadius, paint)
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
