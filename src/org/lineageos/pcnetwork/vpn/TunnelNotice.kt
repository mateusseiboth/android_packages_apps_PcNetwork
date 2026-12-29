package org.lineageos.pcnetwork.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.UserHandle
import org.lineageos.pcnetwork.R

/**
 * The ongoing notification of a connected tunnel, in the person's user: the system shows its VPN key only for
 * VpnService VPNs, so this is how the person sees the tunnel is on, opens the VPN page or disconnects. Posted by
 * the system user's process (TunnelController) through a context of that user.
 */
class TunnelNotice(private val context: Context) {
    fun show(userId: Int, name: String) {
        val user = contextFor(userId) ?: return
        val manager = user.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, user.getString(R.string.vpn_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(user, 0, Intent(ACTION_VPN).setPackage(user.packageName), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(user, 0, Intent(user, TunnelReceiver::class.java).setAction(ACTION_DISCONNECT), PendingIntent.FLAG_IMMUTABLE)
        val icon = Icon.createWithResource(user, R.drawable.ic_vpn_key)
        val notification = Notification.Builder(user, CHANNEL)
            .setSmallIcon(icon)
            .setContentTitle(user.getString(R.string.vpn_notice_title, name))
            .setContentText(user.getString(R.string.vpn_notice_text))
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(icon, user.getString(R.string.vpn_disconnect), stop).build())
            .build()
        runCatching { manager.notify(NOTICE_ID, notification) }
    }

    fun hide(userId: Int) {
        contextFor(userId)?.let { user -> runCatching { user.getSystemService(NotificationManager::class.java).cancel(NOTICE_ID) } }
    }

    private fun contextFor(userId: Int): Context? =
        runCatching { context.createContextAsUser(UserHandle.of(userId), 0) }.getOrNull().takeIf { userId >= 0 }

    companion object {
        const val ACTION_VPN = "org.lineageos.pcnetwork.action.VPN"
        const val ACTION_DISCONNECT = "org.lineageos.pcnetwork.action.VPN_DISCONNECT"
        private const val CHANNEL = "vpn"
        private const val NOTICE_ID = 7001
    }
}

/** The notification's Disconnect, in the person's process: it asks the system user's side (TunnelProvider). */
class TunnelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TunnelNotice.ACTION_DISCONNECT) return
        val pending = goAsync()
        Thread {
            TunnelClient(context).disconnect()
            pending.finish()
        }.start()
    }
}
