package io.github.ybshayu.ns.data;

import io.github.ybshayu.ns.diag.FlightLog;
import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * v3.6.0: keep-alive foreground service. A car launcher that dies must
 * cold-start while the driver watches a black screen, and on a low-RAM
 * Android 4.4 head unit the launcher process used to get killed whenever a
 * heavy app (Amap) filled memory. A foreground service lifts the process
 * priority to foreground level so LMK stops treating it as expendable.
 *
 * The notification is PRIORITY_MIN + invisible-category content so it does
 * not shout in the shade, and the service does literally nothing else.
 */
public class KeepAliveService extends Service {

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // v3.7.0: log service lifecycle so the U-disk log can answer "was the
        // keep-alive service actually alive when the process died?"
        try {
            // v3.9.1: async log - the sync variant used to trigger a full USB
            // mirror on the main thread here (10 s wedge, 20260920 watchdog)
            FlightLog.get(this).log("APP", "保活服务 onCreate（前台服务已挂）");
        } catch (Throwable ignored) {
        }
        try {
            Notification.Builder b = new Notification.Builder(this)
                    .setSmallIcon(android.R.drawable.ic_menu_compass)
                    .setContentTitle("NiSA桌面运行中")
                    .setContentText("保持桌面随时可用")
                    .setPriority(Notification.PRIORITY_MIN)
                    .setOngoing(true);
            /* v1.0.5：Android 8 起前台服务通知必须绑定通知渠道，否则 startForeground
             * 抛 RemoteServiceException（targetSdk 提到 28 后在 8/9 上必现）。
             * 渠道相关类只在 26+ 加载，4.4 车机不受影响。 */
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                io.github.ybshayu.ns.NotifyChannel.apply(this, b);
            }
            startForeground(1, b.build());
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            FlightLog.get(this).log("APP", "保活服务 onStartCommand");
        } catch (Throwable ignored) {
        }
        return START_STICKY;
    }
}
