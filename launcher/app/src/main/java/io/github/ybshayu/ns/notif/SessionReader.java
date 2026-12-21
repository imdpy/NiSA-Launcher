package io.github.ybshayu.ns.notif;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import java.util.List;

/**
 * API 21+ 才加载：从系统「活动的媒体会话」读曲目、时长、播放态和进度。
 *
 * <p>比通知 extras 准得多——通知里的文本各家格式不一样，而会话是播放器自己声明的
 * 元数据；进度、总时长也只有会话里才有。要求调用方已持有「通知使用权」
 * （{@link MusicNotifyService} 本身就是监听器组件，可直接作 token）。
 *
 * <p>4.x 上系统没有 MediaSessionManager，这个类不会被加载。
 */
final class SessionReader {

    private SessionReader() {
    }

    static Track read(Context c, ComponentName listener, String pkg) {
        try {
            MediaSessionManager msm =
                    (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            List<MediaController> list = msm.getActiveSessions(listener);
            if (list == null || list.isEmpty()) return null;

            MediaController pick = null;
            /* 优先取发通知的那个包；没有再退到"正在播放"的那一个。 */
            if (pkg != null && pkg.length() > 0) {
                for (MediaController mc : list) {
                    if (pkg.equals(mc.getPackageName())) {
                        pick = mc;
                        break;
                    }
                }
            }
            if (pick == null) {
                for (MediaController mc : list) {
                    PlaybackState st = mc.getPlaybackState();
                    if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                        pick = mc;
                        break;
                    }
                }
            }
            if (pick == null) return null;

            MediaMetadata md = pick.getMetadata();
            if (md == null) return null;

            Track t = new Track();
            t.pkg = pick.getPackageName();
            t.title = str(md, MediaMetadata.METADATA_KEY_TITLE);
            if (t.title.length() == 0) return null;      // 会话在但没曲目（比如刚启动）
            t.artist = str(md, MediaMetadata.METADATA_KEY_ARTIST);
            t.album = str(md, MediaMetadata.METADATA_KEY_ALBUM);
            t.durationMs = Math.max(0, md.getLong(MediaMetadata.METADATA_KEY_DURATION));

            PlaybackState st = pick.getPlaybackState();
            if (st != null) {
                t.playing = st.getState() == PlaybackState.STATE_PLAYING;
                long p = st.getPosition();
                t.positionMs = p == PlaybackState.PLAYBACK_POSITION_UNKNOWN ? -1 : Math.max(0, p);
            }
            return t;
        } catch (Throwable t) {
            /* 没有通知使用权 / 会话已死：安静返回，通知那条路还在 */
            return null;
        }
    }

    private static String str(MediaMetadata md, String key) {
        try {
            CharSequence v = md.getText(key);
            return v == null ? "" : v.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
