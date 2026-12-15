package com.litere.recorder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecorderService : Service() {

    companion object {
        @Volatile
        var running = false
        const val ACTION_STOP = "com.litere.recorder.STOP"
        const val ACTION_PAUSE = "com.litere.recorder.PAUSE"
        const val CH = "rec"
    }

    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var rec: MediaRecorder? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var file: File? = null
    private var paused = false
    private var startTime = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (running) stopRecording() else stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                togglePause()
                return START_NOT_STICKY
            }
        }
        if (running) return START_NOT_STICKY

        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        val code = intent?.getIntExtra("code", 0) ?: 0
        startTime = System.currentTimeMillis()
        startFg()
        if (data == null) {
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startRecording(code, data)
        } catch (e: Exception) {
            toast("রেকর্ড শুরু করা যায়নি: " + (e.message ?: ""))
            running = false
            cleanup(false)
            stopForeground(true)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun toast(t: String) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    }

    private fun buildNotif(): Notification {
        val fl = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun pi(a: String, c: Int) = PendingIntent.getService(
            this, c, Intent(this, RecorderService::class.java).setAction(a), fl
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), fl)
        val b = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("লাইট রেকর্ডার")
            .setContentText(if (paused) "পজ করা আছে" else "রেকর্ডিং চলছে")
            .setContentIntent(open)
            .setOngoing(true)
        if (!paused) b.setUsesChronometer(true).setWhen(startTime)
        b.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, if (paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause),
                if (paused) "চালু করুন" else "পজ",
                pi(ACTION_PAUSE, 1)
            ).build()
        )
        b.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                "বন্ধ",
                pi(ACTION_STOP, 2)
            ).build()
        )
        return b.build()
    }

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "রেকর্ডিং", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, buildNotif(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, buildNotif())
        }
    }

    private fun startRecording(code: Int, data: Intent) {
        val p = getSharedPreferences("p", Context.MODE_PRIVATE)
        val low = p.getBoolean("low", true)
        val targetH = intArrayOf(480, 720, 1080)[if (low) 0 else p.getInt("res", 0).coerceIn(0, 2)]
        val fps = intArrayOf(24, 30, 60)[if (low) 1 else p.getInt("fps", 1).coerceIn(0, 2)]
        val bitrate = intArrayOf(2, 4, 8)[if (low) 0 else p.getInt("br", 0).coerceIn(0, 2)] * 1_000_000
        val landscape = p.getInt("orient", 0) == 0
        val useMic = p.getBoolean("mic", false) &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val longSide = maxOf(dm.widthPixels, dm.heightPixels)
        val shortSide = minOf(dm.widthPixels, dm.heightPixels)
        val scale = minOf(1f, targetH.toFloat() / shortSide)
        val sw = ((shortSide * scale).toInt() / 2) * 2
        val lw = ((longSide * scale).toInt() / 2) * 2
        val w = if (landscape) lw else sw
        val h = if (landscape) sw else lw

        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        rec = r
        if (useMic) r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        if (useMic) {
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(96000)
            r.setAudioSamplingRate(44100)
        }
        r.setVideoSize(w, h)
        r.setVideoFrameRate(fps)
        r.setVideoEncodingBitRate(bitrate)

        val name = "Rec_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues()
            cv.put(MediaStore.Video.Media.DISPLAY_NAME, name)
            cv.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            cv.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/LiteRecorder")
            cv.put(MediaStore.Video.Media.IS_PENDING, 1)
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
                ?: throw IllegalStateException("ফাইল বানানো যায়নি")
            uri = u
            val d = contentResolver.openFileDescriptor(u, "w")
                ?: throw IllegalStateException("ফাইল খোলা যায়নি")
            pfd = d
            r.setOutputFile(d.fileDescriptor)
        } else {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: throw IllegalStateException("স্টোরেজ পাওয়া যায়নি")
            dir.mkdirs()
            val f = File(dir, name)
            file = f
            r.setOutputFile(f.absolutePath)
        }
        r.prepare()

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(code, data)
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (running) stopRecording()
            }
        }, Handler(Looper.getMainLooper()))

        vd = proj.createVirtualDisplay(
            "LiteRecorder", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, null
        )
        r.start()
        running = true
    }

    private fun togglePause() {
        val r = rec ?: return
        if (!running) return
        try {
            if (paused) r.resume() else r.pause()
            paused = !paused
            getSystemService(NotificationManager::class.java).notify(1, buildNotif())
        } catch (e: Exception) {
            toast("পজ করা যায়নি")
        }
    }

    private fun cleanup(save: Boolean) {
        try { vd?.release() } catch (e: Exception) {}
        vd = null
        try { rec?.release() } catch (e: Exception) {}
        rec = null
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        try { pfd?.close() } catch (e: Exception) {}
        pfd = null
        val u = uri
        if (u != null) {
            try {
                if (save) {
                    val cv = ContentValues()
                    cv.put(MediaStore.Video.Media.IS_PENDING, 0)
                    contentResolver.update(u, cv, null, null)
                } else {
                    contentResolver.delete(u, null, null)
                }
            } catch (e: Exception) {}
        }
        uri = null
        if (!save) file?.delete()
        file = null
    }

    private fun stopRecording() {
        running = false
        var ok = true
        try { rec?.stop() } catch (e: Exception) { ok = false }
        cleanup(ok)
        toast(if (ok) "ভিডিও সেভ হয়েছে (Movies/LiteRecorder)" else "রেকর্ডিং খুব ছোট ছিল, সেভ হয়নি")
        paused = false
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        if (running) stopRecording()
        super.onDestroy()
    }
}
