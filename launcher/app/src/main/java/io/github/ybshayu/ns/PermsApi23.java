package io.github.ybshayu.ns;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.List;

/**
 * API 23+ 的运行时权限实现。<b>只允许在 SDK_INT &ge; 23 时从这个类里调用</b>：
 * 它引用的 checkSelfPermission / requestPermissions 在 Android 4.x 上不存在，
 * 老 Dalvik 一旦加载本类就会因方法解析失败而报错，所以必须由 {@link Perms} 挡在前面。
 */
final class PermsApi23 {

    private PermsApi23() {
    }

    static boolean storage(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean location(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void ensure(Activity a) {
        List<String> need = new ArrayList<String>();
        if (!location(a)) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (!storage(a)) {
            need.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (need.isEmpty()) return;
        try {
            a.requestPermissions(need.toArray(new String[need.size()]), Perms.REQUEST);
        } catch (Throwable ignored) {
            /* 车机把权限申请阉掉了：静默降级，别让桌面起不来 */
        }
    }
}
