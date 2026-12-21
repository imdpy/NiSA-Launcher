package io.github.ybshayu.ns.notif;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import io.github.ybshayu.ns.data.DataHub;
import io.github.ybshayu.ns.diag.FlightLog;

/**
 * 读取音乐 App 的通知 / 媒体会话，喂给桌面（v1.0.6）。
 *
 * <p>原来的限制：只有蓝牙音乐能显示歌名歌词——因为数据来自 HSAE 的 BTMusic binder。
 * 车机上直接跑 QQ音乐、网易云这类 App 时那条通道是空的。它们的播放信息其实都在
 * 通知里（MediaStyle 通知 + 媒体会话），于是这里挂一个通知监听器把它们收下来。
 *
 * <p>需要用户在「设置 → 通知使用权」里勾选本应用；没授权时本服务根本不会被系统绑定，
 * 一切照旧，不会影响蓝牙那条路。
 *
 * <p>API 18（Android 4.3）起就有这个服务，正好对上我们的 minSdk。
 */
public class MusicNotifyService extends NotificationListenerService {

    private static final String TAG = "MusicNotify";
    private static final String ENABLED_KEY = "enabled_notification_listeners";

    /** 当前正在跟的包名，用于"通知被划掉"时判断该不该清槽。 */
    private String activePkg = "";

    @Override
    public void onListenerConnected() {
        log("通知监听已连接");
    }

    @Override
    public void onListenerDisconnected() {
        log("通知监听已断开（系统回收）");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        try {
            String pkg = sbn.getPackageName();
            if (!Track.isMedia(pkg, sbn.getNotification())) return;
            Track t = Track.fromNotification(pkg, sbn.getNotification());
            if (t == null) return;

            /* Android 5+：媒体会话更准（时长/进度/播放态），歌词仍从通知里补。 */
            if (Build.VERSION.SDK_INT >= 21) {
                Track s = SessionReader.read(getApplicationContext(),
                        new ComponentName(this, MusicNotifyService.class), pkg);
                if (s != null) {
                    s.lyric = t.lyric;
                    t = s;
                }
            }

            activePkg = pkg;
            DataHub.get(getApplicationContext()).applyNotifTrack(t.pkg, t.title, t.artist,
                    t.album, t.lyric, t.playing, t.positionMs, t.durationMs);
        } catch (Throwable t) {
            /* 通知解析永远不能把系统回调搞崩 */
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        try {
            String pkg = sbn.getPackageName();
            if (!pkg.equals(activePkg)) return;
            activePkg = "";
            DataHub.get(getApplicationContext()).clearNotifTrack(pkg);
        } catch (Throwable t) {
            /* ignore */
        }
    }

    // ---------------------------------------------------------------- 授权状态

    /** 「通知使用权」是否已经给了本应用。 */
    public static boolean enabled(Context c) {
        try {
            String flat = Settings.Secure.getString(c.getContentResolver(), ENABLED_KEY);
            if (TextUtils.isEmpty(flat)) return false;
            String me = c.getPackageName();
            for (String s : flat.split(":")) {
                if (s == null) continue;
                if (s.startsWith(me + "/") || s.startsWith(me + ":")) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 跳到系统的「通知使用权」列表让用户勾选。 */
    public static void openSettings(Context c) {
        try {
            Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t) {
            /* 少数车机阉割了这个页面：退到应用详情，用户自己找权限 */
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(android.net.Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } catch (Throwable ignored) {
            }
        }
    }

    private void log(String msg) {
        try {
            FlightLog.get(getApplicationContext()).log("NOTIF", msg);
        } catch (Throwable ignored) {
        }
    }
}
