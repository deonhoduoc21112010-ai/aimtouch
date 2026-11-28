package com.freddy.aimtouch

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

data class Box(
    val cx: Float, val cy: Float,
    val w: Float,  val h: Float,
    val score: Float
)

class Detector(ctx: Context) {

    private val model: Interpreter = try {
        Interpreter(load(ctx, "yolov8n_df.tflite"),
            Interpreter.Options().apply { setNumThreads(4) })
    } catch (t: Throwable) {
        throw IllegalStateException("Model lỗi", t)
    }

    private val inputSize = 640
    private val channels  = 3
    private val numAnchors = 8400
    private val numClasses = 80

    private val inputBuf: ByteBuffer = ByteBuffer
        .allocateDirect(1 * inputSize * inputSize * channels * 4)
        .order(ByteOrder.nativeOrder())

    private val output = Array(1) { Array(4 + numClasses) { FloatArray(numAnchors) } }

    fun detect(bmp: Bitmap, confThr: Float = 0.45f): List<Box> {
        val scaled = Bitmap.createScaledBitmap(bmp, inputSize, inputSize, true)

        inputBuf.rewind()
        val pixels = IntArray(inputSize * inputSize)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        for (p in pixels) {
            inputBuf.putFloat(((p shr 16) and 0xFF) / 255f)
            inputBuf.putFloat(((p shr 8)  and 0xFF) / 255f)
            inputBuf.putFloat((p and 0xFF) / 255f)
        }
        inputBuf.rewind()

        model.run(inputBuf, output)

        val sx = bmp.width.toFloat() / inputSize
        val sy = bmp.height.toFloat() / inputSize
        val boxes = ArrayList<Box>()

        for (i in 0 until numAnchors) {
            val personScore = output[0][4 + 0][i]
            if (personScore < confThr) continue

            val cx = output[0][0][i] * sx
            val cy = output[0][1][i] * sy
            val w  = output[0][2][i] * sx
            val h  = output[0][3][i] * sy
            boxes.add(Box(cx, cy, w, h, personScore))
        }
        return nms(boxes, 0.45f)
    }

    private fun nms(b: List<Box>, thr: Float): List<Box> {
        val s = b.sortedByDescending { it.score }.toMutableList()
        val out = ArrayList<Box>()
        while (s.isNotEmpty()) {
            val best = s.removeAt(0)
            out.add(best)
            s.removeAll { iou(it, best) > thr }
        }
        return out
    }

    private fun iou(a: Box, b: Box): Float {
        val ax1 = a.cx - a.w / 2; val ay1 = a.cy - a.h / 2
        val ax2 = a.cx + a.w / 2; val ay2 = a.cy + a.h / 2
        val bx1 = b.cx - b.w / 2; val by1 = b.cy - b.h / 2
        val bx2 = b.cx + b.w / 2; val by2 = b.cy + b.h / 2
        val ix = maxOf(0f, minOf(ax2, bx2) - maxOf(ax1, bx1))
        val iy = maxOf(0f, minOf(ay2, by2) - maxOf(ay1, by1))
        val inter = ix * iy
        val u = a.w * a.h + b.w * b.h - inter
        return if (u <= 0f) 0f else inter / u
    }

    private fun load(ctx: Context, name: String): MappedByteBuffer {
        val fd = ctx.assets.openFd(name)
        return FileInputStream(fd.fileDescriptor).channel.map(
            FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
    }
}
