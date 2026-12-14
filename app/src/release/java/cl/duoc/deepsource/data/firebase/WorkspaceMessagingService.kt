package cl.duoc.deepsource.data.firebase

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cl.duoc.deepsource.MainActivity
import cl.duoc.deepsource.R
import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import cl.duoc.deepsource.notification.NotificationPermissionStore
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class WorkspaceMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val auth = FirebaseAuthRepository.get(this)
        val uid = (auth.session.value as? Session.Verified)?.user?.id ?: return
        FirebasePlatform.devices?.refresh(auth, uid, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        runBlocking {
            val auth = FirebaseAuthRepository.get(this@WorkspaceMessagingService)
            val session = withTimeoutOrNull(2_000) { auth.session.first { it != Session.Loading } }
                as? Session.Verified ?: return@runBlocking
            val uid = session.user.id
            if (!NotificationPermissionStore(this@WorkspaceMessagingService, uid).notificationsEnabled()) return@runBlocking
            val devices = FirebasePlatform.devices ?: return@runBlocking
            synchronized(devices) {
                val notice = PushNotice.authorized(message.data["event"], message.data["binding"], devices.activeBinding(uid))
                if (notice != null && (auth.session.value as? Session.Verified)?.user?.id == uid) show(notice)
            }
        }
    }

    private fun show(notice: PushNotice) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Actualizaciones de proyectos", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val intent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification_time)
            .setContentTitle("DeepSource").setContentText(notice.message)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(pending).setAutoCancel(true).build()
        manager.notify(TAG, notice.ordinal, notification)
    }

    companion object {
        private const val CHANNEL = "workspace_updates"
        private const val TAG = "workspace-push"

        fun clear(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            PushNotice.entries.forEach { manager.cancel(TAG, it.ordinal) }
        }
    }
}
