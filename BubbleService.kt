package com.chessbubble

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class BubbleService : AccessibilityService() {

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var bubble: TextView
    private lateinit var result: TextView
    private lateinit var lp: WindowManager.LayoutParams

    private val ui = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private val hide = Runnable { result.visibility = View.GONE }

    @Volatile
    private var busy = false

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (::root.isInitialized) return
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bubble = TextView(this).apply {
            text = "♞"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCC2E7D32.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        }
        result = TextView(this).apply {
            visibility = View.GONE
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            maxWidth = dp(250)
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xEE222222.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        root.addView(bubble)
        root.addView(result)

        lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(300)
        }
        wm.addView(root, lp)

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longFired = false
        val longRun = Runnable {
            if (!moved) {
                longFired = true
                startCalibration()
            }
        }
        bubble.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = lp.x; startY = lp.y
                    moved = false; longFired = false
                    ui.postDelayed(longRun, 700)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > dp(8) || abs(dy) > dp(8)) {
                        moved = true
                        ui.removeCallbacks(longRun)
                    }
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        wm.updateViewLayout(root, lp)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ui.removeCallbacks(longRun)
                    if (!moved && !longFired && e.action == MotionEvent.ACTION_UP) onTap()
                    true
                }
                else -> false
            }
        }
    }

    override fun onDestroy() {
        if (::root.isInitialized) {
            try { wm.removeView(root) } catch (_: Throwable) {}
        }
        super.onDestroy()
    }

    private fun showResult(t: String, ms: Long = 9000) {
        ui.post {
            result.text = t
            result.visibility = View.VISIBLE
            ui.removeCallbacks(hide)
            ui.postDelayed(hide, ms)
        }
    }

    // ---------------------------------------------------------------- screenshots

    /** Must be called on the main thread. Hides the bubble, grabs the screen, shows it again. */
    private fun capture(cb: (Bitmap?) -> Unit) {
        root.visibility = View.INVISIBLE
        ui.postDelayed({
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                            var bmp: Bitmap? = null
                            try {
                                val hb = r.hardwareBuffer
                                val hw = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)
                                bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                                hw?.recycle()
                                hb.close()
                            } catch (_: Throwable) {
                            }
                            root.visibility = View.VISIBLE
                            cb(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            root.visibility = View.VISIBLE
                            cb(null)
                        }
                    }
                )
            } catch (t: Throwable) {
                root.visibility = View.VISIBLE
                cb(null)
            }
        }, 180)
    }

    /** Call from a background thread. */
    private fun captureBlocking(): Bitmap? {
        var out: Bitmap? = null
        val latch = CountDownLatch(1)
        ui.post {
            capture { b ->
                out = b
                latch.countDown()
            }
        }
        latch.await(8, TimeUnit.SECONDS)
        return out
    }

    // ---------------------------------------------------------------- tap = analyze

    private fun onTap() {
        if (busy) return
        busy = true
        showResult("⏳", 30000)
        bg.execute { flow() }
    }

    private fun flow() {
        try {
            var bmp = captureBlocking()
            if (bmp == null) {
                showResult("اسکرین‌شات نشد. سرویس دسترسی‌پذیری فعاله؟")
                return
            }
            val rect = Store.rect(this)
            val tpl = Store.templates(this)

            if (rect != null && tpl.isNotEmpty()) {
                if (rect.screenW == bmp.width && rect.screenH == bmp.height) {
                    for (attempt in 0..1) {
                        val pos = Vision.parse(bmp!!, rect, tpl)?.let { Vision.position(it) }
                        if (pos != null) {
                            val res = Engine.best(this, pos.fen)
                            if (res != null) {
                                showResult(Engine.describe(pos, res))
                                return
                            }
                        }
                        if (attempt == 0) {
                            // maybe a piece was mid-animation: wait and look again
                            Thread.sleep(1300)
                            bmp = captureBlocking() ?: break
                        }
                    }
                }
            }

            // Backup: ask Claude
            val key = Store.apiKey(this)
            if (key.isBlank()) {
                showResult("صفحه تشخیص داده نشد (و کلید Claude تنظیم نشده). دوباره کالیبره کن.")
                return
            }
            showResult("Claude داره نگاه می‌کنه…", 60000)
            val jpeg = Vision.jpegForClaude(bmp!!, rect)
            showResult(ClaudeFallback.ask(key, jpeg), 15000)
        } catch (t: Throwable) {
            showResult("خطا: ${t.message}")
        } finally {
            busy = false
        }
    }

    // ---------------------------------------------------------------- long press = calibrate

    private fun startCalibration() {
        if (busy) return
        var white: Boolean? = null
        val pts = ArrayList<IntArray>()

        val overlay = FrameLayout(this)
        overlay.setBackgroundColor(0x88000000.toInt())

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(60), dp(16), 0)
        }
        val info = TextView(this).apply {
            text = "کالیبره (بازی باید توی وضعیت شروع باشه):\n۱) رنگت رو انتخاب کن\n۲) گوشه بالا-چپ صفحه شطرنج رو لمس کن\n۳) بعد گوشه پایین-راست"
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val wBtn = Button(this).apply { text = "سفیدم" }
        val bBtn = Button(this).apply { text = "سیاهم" }
        wBtn.setOnClickListener { white = true; info.text = "سفید. حالا گوشه بالا-چپ صفحه رو لمس کن" }
        bBtn.setOnClickListener { white = false; info.text = "سیاه. حالا گوشه بالا-چپ صفحه رو لمس کن" }
        row.addView(wBtn)
        row.addView(bBtn)
        col.addView(info)
        col.addView(row)
        overlay.addView(col)

        overlay.setOnTouchListener { _, e ->
            val w = white
            if (e.action == MotionEvent.ACTION_UP && w != null) {
                pts.add(intArrayOf(e.rawX.toInt(), e.rawY.toInt()))
                val d = dp(14)
                val dot = View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.RED)
                    }
                }
                overlay.addView(dot, FrameLayout.LayoutParams(d, d).apply {
                    leftMargin = e.rawX.toInt() - d / 2
                    topMargin = e.rawY.toInt() - d / 2
                })
                if (pts.size == 2) {
                    try { wm.removeView(overlay) } catch (_: Throwable) {}
                    finishCalibration(pts, w)
                } else {
                    info.text = "حالا گوشه پایین-راست صفحه رو لمس کن"
                }
            }
            true
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(overlay, params)
    }

    private fun finishCalibration(p: List<IntArray>, white: Boolean) {
        busy = true
        showResult("در حال کالیبره…", 10000)
        bg.execute {
            try {
                Thread.sleep(250)
                val bmp = captureBlocking()
                if (bmp == null) {
                    showResult("اسکرین‌شات نشد")
                    return@execute
                }
                val x = minOf(p[0][0], p[1][0])
                val y = minOf(p[0][1], p[1][1])
                val size = (abs(p[0][0] - p[1][0]) + abs(p[0][1] - p[1][1])) / 2
                val rect = BoardRect(x, y, size, bmp.width, bmp.height)
                val t = Vision.calibrate(bmp, rect, white)
                if (t == null) {
                    showResult("کالیبره نشد. مطمئن شو بازی توی وضعیت شروعه و گوشه‌ها رو دقیق لمس می‌کنی.", 12000)
                } else {
                    Store.saveRect(this, rect)
                    Store.saveTemplates(this, t)
                    showResult("✅ کالیبره شد")
                }
            } catch (t: Throwable) {
                showResult("خطا: ${t.message}")
            } finally {
                busy = false
            }
        }
    }
}
