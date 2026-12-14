package com.chessbubble

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
        }

        fun label(t: String, size: Float = 15f) = TextView(this).apply {
            text = t
            textSize = size
            setPadding(0, dp(8), 0, dp(8))
        }

        fun button(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t
            setOnClickListener { onClick() }
        }

        col.addView(label("♞ Chess Bubble", 24f))
        col.addView(
            label(
                "مراحل راه‌اندازی:\n" +
                    "۱) دکمه «تنظیمات اپ» رو بزن، سه‌نقطه بالا → «Allow restricted settings» (اندروید ۱۳ به بالا).\n" +
                    "۲) دکمه «تنظیمات دسترسی‌پذیری» رو بزن، Chess Bubble رو پیدا کن و روشنش کن.\n" +
                    "۳) یه حباب سبز روی صفحه ظاهر می‌شه. توی chess.com یه بازی تازه باز کن (وضعیت شروع).\n" +
                    "۴) روی حباب لمس طولانی بزن تا کالیبره شه (رنگت رو انتخاب کن، دو گوشه صفحه شطرنج رو لمس کن).\n" +
                    "۵) از اون به بعد با یه تپ روی حباب، بهترین حرکت نشون داده می‌شه.\n\n" +
                    "حباب رو می‌شه با کشیدن جابه‌جا کرد."
            )
        )

        col.addView(button("تنظیمات اپ (Allow restricted settings)") {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        })
        col.addView(button("تنظیمات دسترسی‌پذیری") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        val status = label("")
        col.addView(button("تست Stockfish") {
            status.text = "در حال تست…"
            Thread {
                val r = Engine.best(
                    this,
                    "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
                    300
                )
                runOnUiThread {
                    status.text = if (r != null) "✅ Stockfish کار می‌کنه (حرکت تست: ${r.uci})"
                    else "❌ Stockfish اجرا نشد"
                }
            }.start()
        })
        col.addView(status)

        col.addView(label("پشتیبان اختیاری: کلید API کلود (فقط وقتی تشخیص خودکار شکست بخوره استفاده می‌شه)"))
        val key = EditText(this).apply {
            hint = "sk-ant-..."
            setText(Store.apiKey(this@MainActivity))
            setSingleLine()
        }
        col.addView(key)
        col.addView(button("ذخیره کلید") {
            Store.setApiKey(this, key.text.toString())
            status.text = "کلید ذخیره شد"
        })

        val sv = ScrollView(this)
        sv.addView(col)
        setContentView(sv)
    }
}
