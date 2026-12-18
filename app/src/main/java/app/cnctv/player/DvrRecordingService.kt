package app.cnctv.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.cnctv.MainActivity
import app.cnctv.R
import app.cnctv.data.model.Channel
import app.cnctv.data.prefs.SettingsStore
import java.util.Locale

class DvrRecordingService : Service(), StreamRecorder.Listener {

    private lateinit var recorder: StreamRecorder
    private lateinit var settings: SettingsStore
    private lateinit var recordingsRepo: RecordingsRepository
    private var activeChannelName: String = ""

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        recordingsRepo = RecordingsRepository(this, settings)
        recorder = StreamRecorder(this, this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val ch = pendingChannel
                val cand = pendingCandidate
                pendingChannel = null
                pendingCandidate = null
                if (ch != null) {
                    activeChannelName = ch.name
                    startInForeground("Recording ${ch.name} · 00:00")
                    recorder.start(ch, cand, settings.recordingTreeUri)
                } else if (!recorder.isRecording()) {
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                recorder.stop()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onRecordingStarted(channelName: String) {
        isServiceRecording = true
        activeChannelName = channelName
        updateNotification("Recording $channelName · 00:00")
        uiListener?.onRecordingStarted(channelName)
    }

    override fun onRecordingProgress(elapsedSeconds: Int, totalBytes: Long) {
        val m = elapsedSeconds / 60
        val s = elapsedSeconds % 60
        updateNotification(String.format(Locale.US, "Recording %s · %02d:%02d", activeChannelName, m, s))
        uiListener?.onRecordingProgress(elapsedSeconds, totalBytes)
    }

    override fun onRecordingStopped(savedLocation: String) {
        isServiceRecording = false
        val maxGb = settings.dvrMaxStorageGb
        if (maxGb > 0) {
            recordingsRepo.enforceStorageQuota(maxGb)
        }
        uiListener?.onRecordingStopped(savedLocation)
        stopForegroundCompat()
        stopSelf()
    }

    override fun onRecordingError(message: String) {
        isServiceRecording = false
        uiListener?.onRecordingError(message)
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRecording = false
        recorder.release()
    }

    private fun startInForeground(text: String) {
        val notification = buildNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DVR Recordings",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active live TV recordings"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 0, openIntent, piFlags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("cnc tv DVR")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_record)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "cnctv_dvr_channel"
        private const val NOTIF_ID = 4101
        private const val ACTION_START = "app.cnctv.action.START_DVR"
        private const val ACTION_STOP = "app.cnctv.action.STOP_DVR"

        @Volatile
        var isServiceRecording: Boolean = false
            private set

        @Volatile
        private var uiListener: StreamRecorder.Listener? = null

        @Volatile
        private var pendingChannel: Channel? = null

        @Volatile
        private var pendingCandidate: PlaybackCandidate? = null

        fun attachListener(listener: StreamRecorder.Listener?) {
            uiListener = listener
        }

        fun startRecording(context: Context, channel: Channel, candidate: PlaybackCandidate?) {
            pendingChannel = channel
            pendingCandidate = candidate
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopRecording(context: Context) {
            val intent = Intent(context, DvrRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
