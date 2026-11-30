package com.example.autoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

class ClickService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    private var lastClick = 0L

    // Насколько картинка может отличаться (0-255). Меньше = строже.
    private val threshold = 25

    private val loop = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        handler.post(loop)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        super.onDestroy()
    }

    private fun tick() {
        val running = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("running", false)
        if (!running || busy) return
        if (System.currentTimeMillis() - lastClick < 3000) return
        val file = File(filesDir, "template.png")
        if (!file.exists()) return

        busy = true
        takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                try {
                    process(result, file)
                } catch (e: Exception) {
                    // игнорируем, попробуем в следующий раз
                } finally {
                    busy = false
                }
            }

            override fun onFailure(errorCode: Int) {
                busy = false
            }
        })
    }

    private fun process(result: ScreenshotResult, file: File) {
        val buffer = result.hardwareBuffer
        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
        if (hw == null) {
            buffer.close()
            return
        }
        val screen = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        buffer.close()

        val tpl = BitmapFactory.decodeFile(file.path) ?: return

        // Уменьшаем всё, чтобы поиск был быстрым
        val f = max(1, max(tpl.width, tpl.height) / 40)
        val sw = screen.width / f
        val sh = screen.height / f
        val tw = max(4, tpl.width / f)
        val th = max(4, tpl.height / f)
        if (tw >= sw || th >= sh) return

        val smallScreen = Bitmap.createScaledBitmap(screen, sw, sh, true)
        val smallTpl = Bitmap.createScaledBitmap(tpl, tw, th, true)
        val s = toGray(smallScreen)
        val t = toGray(smallTpl)

        val step = 2
        var count = 0
        var ty0 = 0
        while (ty0 < th) {
            var tx0 = 0
            while (tx0 < tw) { count++; tx0 += step }
            ty0 += step
        }

        var best = threshold.toLong() * count
        var bestX = -1
        var bestY = -1

        for (y in 0..(sh - th)) {
            for (x in 0..(sw - tw)) {
                var sum = 0L
                var ok = true
                var ty = 0
                while (ty < th && ok) {
                    var tx = 0
                    while (tx < tw) {
                        sum += abs(s[(y + ty) * sw + x + tx] - t[ty * tw + tx])
                        tx += step
                    }
                    if (sum >= best) ok = false
                    ty += step
                }
                if (ok && sum < best) {
                    best = sum
                    bestX = x
                    bestY = y
                }
            }
        }

        if (bestX >= 0) {
            val cx = ((bestX + tw / 2) * f).toFloat()
            val cy = ((bestY + th / 2) * f).toFloat()
            handler.post { tap(cx, cy) }
        }
    }

    private fun toGray(bmp: Bitmap): IntArray {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val g = IntArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val r = (c shr 16) and 255
            val gr = (c shr 8) and 255
            val b = c and 255
            g[i] = (r * 30 + gr * 59 + b * 11) / 100
        }
        return g
    }

    private fun tap(x: Float, y: Float) {
        lastClick = System.currentTimeMillis()
        val path = Path()
        path.moveTo(x, y)
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }
}
