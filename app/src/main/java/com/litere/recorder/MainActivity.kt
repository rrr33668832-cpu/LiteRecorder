package com.litere.recorder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var p: SharedPreferences
    private lateinit var low: Switch
    private lateinit var mic: Switch
    private lateinit var res: Spinner
    private lateinit var fps: Spinner
    private lateinit var br: Spinner
    private lateinit var ori: Spinner
    private lateinit var btn: Button
    private lateinit var status: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 14f
        setTextColor(Color.parseColor("#A9B4C8"))
        setPadding(0, dp(14), 0, dp(4))
    }

    private fun spinner(items: List<String>, key: String, def: Int): Spinner {
        val s = Spinner(this)
        val a = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        s.adapter = a
        s.setSelection(p.getInt(key, def))
        s.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                p.edit().putInt(key, pos).apply()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return s
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = getSharedPreferences("p", MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        root.addView(TextView(this).apply {
            text = "লাইট রেকর্ডার"
            textSize = 26f
            setTextColor(Color.WHITE)
        })

        low = Switch(this).apply {
            text = "কম RAM মোড (480p, 30 FPS, 2 Mbps)"
            isChecked = p.getBoolean("low", true)
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(low)

        root.addView(label("রেজোলিউশন"))
        res = spinner(listOf("480p", "720p", "1080p"), "res", 0)
        root.addView(res)

        root.addView(label("ফ্রেম রেট"))
        fps = spinner(listOf("24 FPS", "30 FPS", "60 FPS"), "fps", 1)
        root.addView(fps)

        root.addView(label("বিটরেট"))
        br = spinner(listOf("2 Mbps", "4 Mbps", "8 Mbps"), "br", 0)
        root.addView(br)

        root.addView(label("ভিডিওর দিক"))
        ori = spinner(listOf("ল্যান্ডস্কেপ (গেমের জন্য)", "পোর্ট্রেট"), "orient", 0)
        root.addView(ori)

        mic = Switch(this).apply {
            text = "আমার কণ্ঠ রেকর্ড (মাইক)"
            isChecked = p.getBoolean("mic", false)
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(mic)

        btn = Button(this).apply {
            setBackgroundColor(Color.parseColor("#FF4D4D"))
            setTextColor(Color.WHITE)
            textSize = 18f
        }
        root.addView(btn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(24) })

        status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#A9B4C8"))
            setPadding(0, dp(12), 0, dp(12))
        }
        root.addView(status)

        val videos = Button(this).apply { text = "ভিডিও দেখুন" }
        root.addView(videos)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F1420"))
            addView(root)
        })

        low.setOnCheckedChangeListener { _, c ->
            p.edit().putBoolean("low", c).apply()
            applyLow()
        }
        mic.setOnCheckedChangeListener { _, c -> p.edit().putBoolean("mic", c).apply() }

        btn.setOnClickListener {
            if (RecorderService.running) {
                startService(Intent(this, RecorderService::class.java).setAction(RecorderService.ACTION_STOP))
                btn.postDelayed({ refresh() }, 700)
            } else {
                begin()
            }
        }
        videos.setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*"))
            } catch (e: Exception) {
                Toast.makeText(this, "গ্যালারিতে Movies/LiteRecorder ফোল্ডার দেখুন", Toast.LENGTH_LONG).show()
            }
        }
        applyLow()
    }

    private fun applyLow() {
        val l = low.isChecked
        if (l) {
            res.setSelection(0)
            fps.setSelection(1)
            br.setSelection(0)
        }
        res.isEnabled = !l
        fps.isEnabled = !l
        br.isEnabled = !l
    }

    private fun refresh() {
        val r = RecorderService.running
        btn.text = if (r) "রেকর্ডিং বন্ধ করুন" else "রেকর্ডিং শুরু করুন"
        status.text = if (r) "রেকর্ডিং চলছে।" else "শুরু চাপলে অ্যাপ নিজে নিচে চলে যাবে। তারপর গেম খুলুন। বন্ধ করতে ওপর থেকে নোটিফিকেশন টানুন।"
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun begin() {
        val need = mutableListOf<String>()
        if (mic.isChecked && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1) else askProjection()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (mic.isChecked && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            mic.isChecked = false
        }
        askProjection()
    }

    private fun askProjection() {
        val m = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(m.createScreenCaptureIntent(), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 2) return
        if (resultCode == RESULT_OK && data != null) {
            val i = Intent(this, RecorderService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            startForegroundService(i)
            moveTaskToBack(true)
        } else {
            status.text = "স্ক্রিন রেকর্ডের অনুমতি দেওয়া হয়নি।"
        }
    }
}
