package com.example.autoclicker

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var preview: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        Thread.setDefaultUncaughtExceptionHandler { _, e ->
            prefs.edit().putString("crash", Log.getStackTraceString(e)).commit()
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(40, 80, 40, 40)

        val crash = prefs.getString("crash", null)
        if (crash != null) {
            val err = TextView(this)
            err.setTextIsSelectable(true)
            err.textSize = 11f
            err.setTextColor(0xFFCC0000.toInt())
            err.text = "ОШИБКА:\n" + crash.take(900)
            root.addView(err)
            root.addView(makeButton("Скрыть ошибку") {
                prefs.edit().remove("crash").apply()
                recreate()
            })
        }

        status = TextView(this)
        status.textSize = 17f

        preview = ImageView(this)
        preview.layoutParams = LinearLayout.LayoutParams(400, 400)
        preview.scaleType = ImageView.ScaleType.FIT_CENTER

        root.addView(status)
        root.addView(preview)
        root.addView(makeButton("1. Включить службу (настройки)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(makeButton("2. Выбрать картинку") {
            val i = Intent(Intent.ACTION_GET_CONTENT)
            i.type = "image/*"
            startActivityForResult(i, 1)
        })
        root.addView(makeButton("3. СТАРТ") {
            setRunning(true)
        })
        root.addView(makeButton("СТОП") {
            setRunning(false)
        })

        setContentView(root)
    }

    private fun makeButton(label: String, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { action() }
        return b
    }

    private fun setRunning(value: Boolean) {
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putBoolean("running", value).apply()
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == 1 && resultCode == RESULT_OK) {
            val stream = contentResolver.openInputStream(uri) ?: return
            val bmp = BitmapFactory.decodeStream(stream)
            stream.close()
            if (bmp != null) {
                val out = FileOutputStream(File(filesDir, "template.png"))
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.close()
            }
            refresh()
        }
    }

    private fun refresh() {
        val enabledList = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        val serviceOn = enabledList.contains(packageName)
        val file = File(filesDir, "template.png")
        val hasImage = file.exists()
        val running = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("running", false)

        if (hasImage) {
            preview.setImageBitmap(BitmapFactory.decodeFile(file.path))
        }

        status.text = "Служба: " + (if (serviceOn) "включена" else "ВЫКЛЮЧЕНА") + "\n" +
            "Картинка: " + (if (hasImage) "выбрана" else "не выбрана") + "\n" +
            "Поиск: " + (if (running) "РАБОТАЕТ" else "остановлен")
    }
}
