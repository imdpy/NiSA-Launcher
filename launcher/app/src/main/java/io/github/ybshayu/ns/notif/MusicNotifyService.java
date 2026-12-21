package io.github.ybshayu.ns.notif;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;

import io.github.ybshayu.ns.data.DataHub;
import io.github.ybshayu.ns.diag.FlightLog;

/**
 * 读取音乐 App 的通知 / 媒体会话，喂给桌面（v1.0.6，v1.0.8 补自检与轮询）。
 *
 * <p>原来的限制：只有蓝牙音乐能显示歌名歌词——因为数据来自 HSAE 的 BTMusic binder。
 * 车机上直接跑 QQ音乐、网易云这类 App 时那条通道是空的。它们的播放信息其实都在
 * 通知里（MediaStyle 通知 + 媒体会话），于是这里挂一个通知监听器把它们收下来。
 *
 * <p>需要用户在「设置 → 通知使用权」里勾选本应用；没授权时本服务根本不会被系统绑定，
 * 一切照旧，不会影响蓝牙那条路。
 *
 * <p>v1.0.8 的两处补强，都是冲着"收不到"去的：
 * <ul>
 *   <li><b>轮询当前通知</b>：系统只在通知"变化"时回调。授权前就已经在放的那首歌不会补发，
 *       播放器不刷新进度就再也不回调。这里每 3 秒主动扫一遍活动通知（反射调
 *       {@code getActiveNotifications}，4.x 没有这个方法），顺带把进度刷新。</li>
 *   <li><b>自检计数</b>：记下收到多少条通知、认出多少条媒体通知、最近一条来自哪个包，
 *       设置页那行直接显示。车机上没有 adb，这是唯一能远程判断"卡在哪一步"的办法。</li>
 * </ul>
 *
 * <p>API 18（Android 4.3）起就有这个服务，正好对上我们的 minSdk。
 */
public class MusicNotifyService extends NotificationListenerService {

    private static final String TAG = "MusicNotify";
    private static final String ENABLED_KEY = "enabled_notification_listeners";

    /** 轮询间隔：够快跟上换歌，又不至于把 CPU 拖起来。 */
    private static final long SCAN_MS = 3000;

    /* ---- v1.0.8 自检（设置页只读展示，进程内静态就够） ---- */
    /** 收到的通知总条数（任何应用）。 */
    public static volatile int seenAll;
    /** 其中判定为"媒体"的条数。 */
    public static volatile int seenMedia;
    /** 最近一条通知的包名（不分类型，专门用来排查"到底有没有回调"）。 */
    public static volatile String lastPkg = "";

    /** 当前正在跟的包名，用于"通知被划掉"时判断该不该清槽。 */
    private String activePkg = "";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable scanTask = new Runnable() {
        public void run() {
            try {
                scanActive();
            } catch (Throwable ignored) {
                /* 轮询失败不能把服务搞挂，下一轮再说 */
            }
            ui.postDelayed(this, SCAN_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        log("服务已创建");
    }

    @Override
    public void onDestroy() {
        ui.removeCallbacks(scanTask);
        log("服务已销毁");
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        log("通知监听已连接");
        ui.removeCallbacks(scanTask);
        ui.postDelayed(scanTask, 800);
    }

    @Override
    public void onListenerDisconnected() {
        ui.removeCallbacks(scanTask);
        log("通知监听已断开（系统回收）");
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        handle(sbn, "post");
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

    /** 通知回调与轮询共用的一条处理链。 */
    private void handle(StatusBarNotification sbn, String from) {
        if (sbn == null) return;
        try {
            String pkg = sbn.getPackageName();
            seenAll++;
            lastPkg = pkg;
            if (!Track.isMedia(pkg, sbn.getNotification())) return;
            seenMedia++;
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

            DataHub hub = DataHub.get(getApplicationContext());
            /* 轮询每 3 秒来一次：没换歌就别重复写（否则进度估算会被反复重置） */
            if ("scan".equals(from) && pkg.equals(activePkg) && t.title.equals(hub.notifTitle())) {
                return;
            }

            activePkg = pkg;
            hub.applyNotifTrack(t.pkg, t.title, t.artist,
                    t.album, t.lyric, t.playing, t.positionMs, t.durationMs);
            if (!"scan".equals(from)) {
                log("收录 " + pkg + " · " + t.title);
            }
        } catch (Throwable t) {
            /* 通知解析永远不能把系统回调搞崩 */
        }
    }

    /**
     * 主动扫一遍当前还在通知栏里的通知，取最后一条媒体通知喂给桌面。
     *
     * <p>{@code getActiveNotifications()} 在不同版本签名不一样，统一走反射：
     * 老系统（4.3）没有这个方法就安静跳过，不影响回调那条路。
     */
    private void scanActive() {
        Object arr = null;
        try {
            java.lang.reflect.Method m =
                    NotificationListenerService.class.getMethod("getActiveNotifications");
            arr = m.invoke(this);
        } catch (Throwable ignored) {
        }
        if (!(arr instanceof StatusBarNotification[])) return;
        StatusBarNotification[] list = (StatusBarNotification[]) arr;

        StatusBarNotification pick = null;
        for (StatusBarNotification s : list) {
            if (s == null) continue;
            try {
                if (!Track.isMedia(s.getPackageName(), s.getNotification())) continue;
            } catch (Throwable ignored) {
                continue;
            }
            /* 后出现的覆盖前面的：通知栏里越靠后越"新"，和用户看到的一致 */
            pick = s;
        }
        if (pick != null) handle(pick, "scan");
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

    /** 设置页那行的一句话自检（v1.0.8）：授权没有、收到多少、最近来自谁。 */
    public static String diagText(Context c) {
        if (!enabled(c)) return "未授权 · 点上面「读取音乐通知」去勾选";
        StringBuilder sb = new StringBuilder();
        sb.append("已授权 · 收到 ").append(seenAll).append(" 条通知");
        sb.append("（媒体 ").append(seenMedia).append(" 条）");
        if (lastPkg.length() > 0) sb.append(" · 最近 ").append(lastPkg);
        return sb.toString();
    }

    /**
     * 让系统重新绑定本监听器（API 24+，反射调用）。
     *
     * <p>用武之地：勾了通知使用权、但服务因为进程被杀/系统回收一直没连上，
     * 表现为"授权了却一条通知都收不到"。点一下设置页那行强制重绑。
     * 4.x~6.0 没有这个方法，返回 false，靠系统自己重连。
     */
    public static boolean requestRebind(Context c) {
        try {
            ComponentName cn = new ComponentName(c, MusicNotifyService.class);
            java.lang.reflect.Method m = NotificationListenerService.class
                    .getMethod("requestRebind", ComponentName.class);
            m.invoke(null, cn);
            return true;
        } catch (Throwable t) {
            return false;
        }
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
