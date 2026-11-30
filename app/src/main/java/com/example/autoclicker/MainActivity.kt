package com.example.autoclicker

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

class ClickService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false
    private var lastClick = 0L
    private var clicks = 0
    private var shots = 0

    // Допустимое отличие: 0.0 = идеально, 1.0 = совсем не похоже
    private val maxRatio = 0.45

    private val loop = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 1200)
        }
    }

    override fun onServiceConnected() {
        diag("служба запущена")
        handler.post(loop)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        super.onDestroy()
    }

    private fun diag(text: String) {
        val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        getSharedPreferences("cfg", MODE_PRIVATE).edit()
            .putString("diag", t + " " + text + "\nСнимков: " + shots + ", нажатий: " + clicks)
            .apply()
    }

    private fun tick() {
        val running = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("running", false)
        if (!running || busy) return
        if (System.currentTimeMillis() - lastClick < 3000) return
        val file = File(filesDir, "template.png")
        if (!file.exists()) {
            diag("нет картинки")
            return
        }

        busy = true
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    shots++
                    try {
                        process(result, file)
                    } catch (e: Throwable) {
                        diag("ошибка: " + e.toString().take(150))
                    } finally {
                        busy = false
                    }
                }

                override fun onFailure(errorCode: Int) {
                    diag("снимок экрана не удался, код " + errorCode)
                    busy = false
                }
            })
        } catch (e: Throwable) {
            diag("ошибка снимка: " + e.toString().take(150))
            busy = false
        }
    }

    private fun process(result: ScreenshotResult, file: File) {
        val buffer = result.hardwareBuffer
        val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
        if (hw == null) {
            buffer.close()
            diag("не удалось прочитать снимок")
            return
        }
        val screen = hw.copy(Bitmap.Config.ARGB_8888, false)
        hw.recycle()
        buffer.close()

        val tpl = BitmapFactory.decodeFile(file.path)
        if (tpl == null) {
            diag("не удалось открыть картинку")
            return
        }

        val f = max(1, max(tpl.width, tpl.height) / 24)
        val sw = screen.width / f
        val sh = screen.height / f
        val tw = max(4, tpl.width / f)
        val th = max(4, tpl.height / f)
        if (tw >= sw || th >= sh) {
            diag("картинка слишком большая")
            return
        }

        val s = toGray(Bitmap.createScaledBitmap(screen, sw, sh, true))
        val t = toGray(Bitmap.createScaledBitmap(tpl, tw, th, true))

        // Сумма яркостей по экрану (для быстрого среднего в любом квадрате)
        val iw = sw + 1
        val integ = LongArray(iw * (sh + 1))
        for (y in 0 until sh) {
            var row = 0L
            for (x in 0 until sw) {
                row += s[y * sw + x]
                integ[(y + 1) * iw + x + 1] = integ[y * iw + x + 1] + row
            }
        }

        val area = tw * th
        var tsum = 0L
        for (v in t) tsum += v
        val tmean = (tsum / area).toInt()

        val step = 2
        var norm = 0L
        var ty0 = 0
        while (ty0 < th) {
            var tx0 = 0
            while (tx0 < tw) {
                norm += abs(t[ty0 * tw + tx0] - tmean)
                tx0 += step
            }
            ty0 += step
        }
        if (norm < 200) {
            diag("картинка однотонная, выбери другую")
            return
        }

        var best = norm
        var bestX = -1
        var bestY = -1

        for (y in 0..(sh - th)) {
            for (x in 0..(sw - tw)) {
                val total = integ[(y + th) * iw + x + tw] - integ[y * iw + x + tw] -
                    integ[(y + th) * iw + x] + integ[y * iw + x]
                val pm = (total / area).toInt()
                var sum = 0L
                var ok = true
                var ty = 0
                while (ty < th && ok) {
                    var tx = 0
                    while (tx < tw) {
                        sum += abs((s[(y + ty) * sw + x + tx] - pm) - (t[ty * tw + tx] - tmean))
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

        val similarity = if (bestX >= 0) ((1.0 - best.toDouble() / norm) * 100).toInt() else 0
        val needed = ((1.0 - maxRatio) * 100).toInt()

        if (bestX >= 0 && best <= maxRatio * norm) {
            val cx = ((bestX + tw / 2) * f).toFloat()
            val cy = ((bestY + th / 2) * f).toFloat()
            clicks++
            diag("нашёл (похожесть " + similarity + "%), нажимаю")
            handler.post { tap(cx, cy) }
        } else {
            diag("не нашёл. Лучшее совпадение " + similarity + "%, нужно хотя бы " + needed + "%")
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
