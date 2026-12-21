package io.github.ybshayu.ns.data;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.KeyEvent;

/**
 * 媒体键发送器（v1.0.6）。
 *
 * <p>给「本机音乐 App」那一路用：这类播放器没有 HSAE binder，控制它只能靠系统媒体键，
 * 由系统转给当前活动的媒体会话——QQ音乐、网易云、酷狗都吃这一套。
 *
 * <p>API 19 起走 {@code AudioManager.dispatchMediaKeyEvent}；4.3 没有这个方法，
 * 用反射探测，失败再退回 {@code ACTION_MEDIA_BUTTON} 广播（老系统那套）。
 * 全程反射，老 Dalvik 不会因为解析不到新方法而报错。
 */
public final class MediaKeys {

    public static final int PREV = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
    public static final int PLAY_PAUSE = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
    public static final int NEXT = KeyEvent.KEYCODE_MEDIA_NEXT;

    private MediaKeys() {
    }

    public static void send(Context c, int code) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                long now = SystemClock.uptimeMillis();
                java.lang.reflect.Method m = AudioManager.class
                        .getMethod("dispatchMediaKeyEvent", KeyEvent.class);
                m.invoke(am, new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
                m.invoke(am, new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
                return;
            }
        } catch (Throwable ignored) {
            /* 方法不存在 / 车机阉割：走下面的广播兜底 */
        }
        try {
            Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON);
            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_DOWN, code));
            app.sendOrderedBroadcast(i, null);
            i.putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(KeyEvent.ACTION_UP, code));
            app.sendOrderedBroadcast(i, null);
        } catch (Throwable ignored) {
        }
    }
}
