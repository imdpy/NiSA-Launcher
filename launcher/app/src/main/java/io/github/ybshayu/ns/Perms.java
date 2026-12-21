package io.github.ybshayu.ns;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/**
 * 运行时权限入口（v1.0.5 起 targetSdk 28 才需要）。
 *
 * <p>为什么有这一层：targetSdk 从 19 提到 28 后，权限模型从"安装时全给"变成
 * "运行时申请"——不申请的话指南针的 GPS 航向、壁纸页对 U 盘/车机存储的扫描、
 * 外部存储日志会全部静默失效（代码里都是 try/catch 降级，不崩但功能没了）。
 *
 * <p>三层结构，关键是<b>老系统不能被新 API 连累</b>：
 * <ul>
 *   <li>本类：所有版本都能安全加载，只做 SDK 判断后转发；</li>
 *   <li>{@link PermsApi23}：真正调用 checkSelfPermission / requestPermissions，
 *       <b>只在 API 23+ 才会被加载</b>（4.4 的 Dalvik 找不到这些方法，加载就会报错）；</li>
 *   <li>申请结果由 {@code HomeActivity.onRequestPermissionsResult} 接住。</li>
 * </ul>
 */
public final class Perms {

    /** requestPermissions 的请求码（"nS"）。 */
    public static final int REQUEST = 0x6E53;

    private static final String PREFS = "nisa_perms";
    private static final String K_ASKED = "asked";

    private Perms() {
    }

    /** 能不能读外部存储（U 盘 / 车机存储的壁纸、日志）。API 22 及以下恒 true。 */
    public static boolean storage(Context c) {
        return Build.VERSION.SDK_INT < 23 || PermsApi23.storage(c);
    }

    /** 有没有定位权限（极简页指南针、天气定位兜底）。API 22 及以下恒 true。 */
    public static boolean location(Context c) {
        return Build.VERSION.SDK_INT < 23 || PermsApi23.location(c);
    }

    /** 开屏问一次；用户拒了就不再纠缠。 */
    public static void ensure(Activity a) {
        ensure(a, false);
    }

    /**
     * @param force true = 不管问过没有都再问一次（进壁纸页这种"用户确实要用"的时机），
     *              系统层面已勾"不再询问"时不会弹窗，直接失败，安全。
     */
    public static void ensure(Activity a, boolean force) {
        if (a == null || Build.VERSION.SDK_INT < 23) return;
        if (!force && asked(a)) return;
        markAsked(a);
        PermsApi23.ensure(a);
    }

    private static boolean asked(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            return sp.getBoolean(K_ASKED, false);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void markAsked(Context c) {
        try {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(K_ASKED, true).apply();
        } catch (Throwable ignored) {
        }
    }
}
