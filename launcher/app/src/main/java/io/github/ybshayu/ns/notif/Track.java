package io.github.ybshayu.ns.notif;

import android.app.Notification;
import android.os.Bundle;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 一条「媒体通知」解析出来的曲目（v1.0.6）。
 *
 * <p>为什么从通知取数据：车机上直接跑的 QQ音乐 / 网易云这类 App，音频不走 A2DP，
 * HSAE 的 BTMusic binder 里什么都没有，桌面就只能显示"未在播放"。它们的
 * 播放状态其实全在通知里（MediaStyle + 媒体会话），所以这里把通知当数据源。
 *
 * <p>取得到的字段：歌名（android.title）、副行（android.text，一般是"歌手 - 专辑"）、
 * 展开行（android.bigText，有的播放器会把当前歌词放这里）、子行（android.subText）。
 * <b>歌词只在播放器自己写进通知时才有</b>，通知里没有词就是没有，桌面不编造。
 */
public final class Track {

    /** 常见音乐 App 包名（老系统拿不到 mediaSession/template 时的兜底识别）。 */
    private static final Set<String> MUSIC_PKGS = new HashSet<String>(Arrays.asList(
            "com.tencent.qqmusic",              // QQ音乐
            "com.netease.cloudmusic",           // 网易云音乐
            "com.kugou.android",                // 酷狗
            "cn.kuwo.player", "com.kuwo.player",// 酷我
            "com.ximalaya.ting.android",        // 喜马拉雅
            "com.spotify.music",
            "com.google.android.music",
            "com.miui.player", "com.oppo.music", "com.coloros.music",
            "com.android.music", "com.htc.music", "com.sonyericsson.music",
            /* v1.0.8：车机版包名和手机版不一定一样，常见的几个直接列上 */
            "com.tencent.qqmusiccar", "com.kugou.android.car",
            "com.netease.cloudmusic.car", "cn.kuwo.kwmusiccar",
            "com.baidu.audiobook", "com.ting.mp3.android"
    ));

    public String pkg = "";
    public String title = "";
    public String artist = "";
    public String album = "";
    /** 当前歌词行：只有播放器写进通知（bigText / subText）时才有值。 */
    public String lyric = "";
    public boolean playing;
    /** 真实播放位置（毫秒）；-1 = 没有可靠进度，交给桌面按时钟估算。 */
    public long positionMs = -1;
    public long durationMs;

    public boolean hasData() {
        return title != null && title.length() > 0;
    }

    /**
     * 这条通知算不算"音乐播放"。
     *
     * <p>四个判据，命中一个就算：分类是 transport、带媒体会话 token、
     * 模板是 MediaStyle、包名在音乐 App 白名单里。这样既不会把微信消息当歌，
     * 也不会漏掉用自定义通知样式的国产播放器。
     */
    static boolean isMedia(String pkg, Notification n) {
        if (n == null) return false;
        try {
            if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
            Bundle ex = n.extras;
            if (ex == null) return false;
            if (ex.containsKey("android.mediaSession")) return true;
            String tpl = ex.getString("android.template");
            if (tpl != null && tpl.contains("MediaStyle")) return true;
            if (pkg != null && (MUSIC_PKGS.contains(pkg) || looksLikeMusic(pkg))) return true;
            /* v1.0.8：有些车机版播放器上面几个标记一个都不给，但通知里带进度条和标题。
             * 这类也认——真机上「收到通知但认不出来」比「把通知当歌」烦得多。 */
            if (ex.getInt("android.progressMax", 0) > 0
                    && ex.getCharSequence("android.title") != null) return true;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 包名里带音乐语义的也当真（覆盖各种定制车机版，名字五花八门）。 */
    private static boolean looksLikeMusic(String pkg) {
        String p = pkg.toLowerCase();
        return p.contains("music") || p.contains("audio") || p.contains("player")
                || p.contains("kugou") || p.contains("kuwo") || p.contains("qqmusic")
                || p.contains("musicbox") || p.contains("podcast");
    }

    /** 从通知 extras 里抠出曲目。拿不到歌名返回 null（宁可不显示，也别显示半条）。 */
    static Track fromNotification(String pkg, Notification n) {
        if (n == null || n.extras == null) return null;
        Bundle ex = n.extras;
        String title = cs(ex, "android.title");
        if (title.length() == 0) return null;

        Track t = new Track();
        t.pkg = pkg == null ? "" : pkg;
        t.title = title;

        String text = cs(ex, "android.text");
        String sub = cs(ex, "android.subText");
        String big = cs(ex, "android.bigText");

        /* 副行一般是「歌手 - 专辑」；有的播放器只有歌手，有的干脆放歌词。 */
        if (text.length() > 0) {
            int sep = text.indexOf(" - ");
            if (sep > 0 && sep < text.length() - 3) {
                t.artist = text.substring(0, sep).trim();
                t.album = text.substring(sep + 3).trim();
            } else {
                t.artist = text;
            }
        }

        /* 歌词行：优先展开行，其次子行；和歌名/歌手重复的当作没有。 */
        String lyr = "";
        if (big.length() > 0 && !big.equals(text) && !big.equals(title)
                && !big.equals(t.artist) && !big.equals(t.album)) {
            lyr = big;
        } else if (sub.length() > 0 && !sub.equals(text) && !sub.equals(title)
                && !sub.equals(t.artist)) {
            lyr = sub;
        }
        t.lyric = lyr;

        /* 播放态：MediaStyle 通知用 FLAG_ONGOING 表示还在（暂停也 ongoing），
         * 真正准确的状态由媒体会话给出，这里只是兜底。 */
        int flags = n.flags;
        t.playing = (flags & Notification.FLAG_ONGOING_EVENT) != 0;
        return t;
    }

    private static String cs(Bundle b, String key) {
        try {
            CharSequence v = b.getCharSequence(key);
            return v == null ? "" : v.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
