package io.github.ybshayu.ns;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

/**
 * API 26+ 的通知渠道。Android 8 起前台服务的通知<b>必须</b>绑定渠道，
 * 否则 startForeground 直接抛 RemoteServiceException（targetSdk 提到 28 后必现）。
 *
 * <p>同样只能在 SDK_INT &ge; 26 时加载：NotificationChannel 在 4.x 上不存在。
 */
public final class NotifyChannel {

    public static final String ID = "nisa_keepalive";

    private NotifyChannel() {
    }

    /** 建渠道（幂等）+ 把渠道绑到 Builder 上。 */
    public static Notification.Builder apply(Context c, Notification.Builder b) {
        if (Build.VERSION.SDK_INT < 26) return b;   // 兜底：调用方本来就会判版本
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        ID, "桌面保活", NotificationManager.IMPORTANCE_MIN);
                ch.setDescription("让桌面常驻，避免被低内存清理");
                ch.setShowBadge(false);
                ch.enableLights(false);
                ch.enableVibration(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            b.setChannelId(ID);
        } catch (Throwable ignored) {
            /* 渠道建不出来也别让保活服务挂掉 */
        }
        return b;
    }
}
