package com.codezyu.library

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.*

/** Only an explicit tap on the summary button starts a foreground job. */
class SummaryService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending
        get() = (application as LibraryApp).summaries

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("book")
        val ai = pending[id]
        if (ai == null) {
            if (pending.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        val channel = "book-summary"
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(channel, "全书摘要", NotificationManager.IMPORTANCE_LOW)
        )
        val notification =
            Notification.Builder(this, channel)
                .setSmallIcon(R.drawable.library_foreground)
                .setContentTitle("正在总结图书")
                .setContentText("已完成的分段会自动保存，可返回阅读助手查看进度。")
                .setOngoing(true)
                .build()
        try {
            ServiceCompat.startForeground(
                this,
                1,
                notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                else 0,
            )
        } catch (e: IllegalStateException) {
            pending.remove(id)
            ai.status = "无法在后台开始总结，请返回阅读页重试"
            if (pending.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            try {
                ai.start(true)
            } finally {
                pending.remove(id)
                if (pending.isEmpty()) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun begin(app: LibraryApp, ai: ReadingAI) {
            val id = ai.book.id
            if (id in app.summaries || ai.running) return
            app.summaries[id] = ai
            try {
                app.startForegroundService(
                    Intent(app, SummaryService::class.java).putExtra("book", id)
                )
            } catch (e: IllegalStateException) {
                app.summaries.remove(id)
                ai.status = "无法在后台开始总结，请返回阅读页重试"
            }
        }
    }
}
