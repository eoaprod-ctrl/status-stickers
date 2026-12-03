package com.eoaprod.stickers

import android.app.Notification
import android.graphics.drawable.Drawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Collects the small icons of current notifications, so our bar can show them like the real one. */
class NotifListener : NotificationListenerService() {

    companion object {
        @Volatile var icons: List<Drawable> = emptyList()
            private set
        var connected = false
            private set
    }

    override fun onListenerConnected() { connected = true; refresh() }
    override fun onListenerDisconnected() { connected = false }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = refresh()

    private fun refresh() {
        val list = runCatching { activeNotifications }.getOrNull() ?: return
        val seen = HashSet<String>()
        val out = ArrayList<Drawable>()
        for (sbn in list.sortedByDescending { it.postTime }) {
            val n = sbn.notification
            if (sbn.packageName == packageName) continue
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 && list.count { it.packageName == sbn.packageName } > 1) continue
            if (n.priority < Notification.PRIORITY_LOW && (n.flags and Notification.FLAG_ONGOING_EVENT) == 0) continue
            if (!seen.add(sbn.packageName)) continue
            val d = runCatching { n.smallIcon?.loadDrawable(this) }.getOrNull() ?: continue
            out += d.mutate()
            if (out.size >= 5) break
        }
        icons = out
        OverlayService.instance?.let { s -> s.mainExecutorPost { s.refreshBar() } }
    }
}
