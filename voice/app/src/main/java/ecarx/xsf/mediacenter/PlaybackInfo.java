package ecarx.xsf.mediacenter;

import android.app.PendingIntent;
import android.net.Uri;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.UUID;

/**
 * ecarx.xsf.mediacenter.IMusicPlaybackInfo: the media center reads what is playing by calling
 * back into this binder, one field per transaction code (codes from the Russian app).
 */
public final class PlaybackInfo extends Binder {
    public static final String DESCRIPTOR = "ecarx.xsf.mediacenter.IMusicPlaybackInfo";
    public static final int PAUSED = 0, PLAYING = 1, STOPPED = 2;
    public static final int SOURCE_MUSIC = 6, SOURCE_RADIO = 12;

    public String packageName = "", appName = "", title = "", artist = "", album = "";
    public String lyricContent = "", lyricSentence = "", radioStationName = "", iconUri = "";
    public Uri lyric = Uri.EMPTY, artwork = Uri.EMPTY;
    public long duration;
    public int playbackStatus = PLAYING, sourceType = SOURCE_MUSIC, radioMode;
    public PendingIntent launchIntent, playerIntent;

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            if (reply != null) reply.writeString(DESCRIPTOR);
            return true;
        }
        if (reply == null) return super.onTransact(code, data, reply, flags);
        switch (code) {
            case 1: begin(data, reply); pending(reply, launchIntent); return true;
            case 2: begin(data, reply); reply.writeString(title); return true;
            case 3: begin(data, reply); reply.writeString(artist); return true;
            case 4: begin(data, reply); reply.writeString(album); return true;
            case 6: begin(data, reply); reply.writeString(radioStationName); return true;
            case 7: begin(data, reply); reply.writeLong(duration); return true;
            case 9: begin(data, reply); reply.writeInt(sourceType); return true;
            case 11: begin(data, reply); reply.writeInt(playbackStatus); return true;
            case 12: begin(data, reply); reply.writeString(lyricContent); return true;
            case 13: begin(data, reply); reply.writeInt(1); lyric.writeToParcel(reply, 1); return true;
            case 14: begin(data, reply); reply.writeString(lyricSentence); return true;
            case 16: begin(data, reply); reply.writeInt(1); artwork.writeToParcel(reply, 1); return true;
            case 19: begin(data, reply); reply.writeInt(radioMode); return true;
            case 24: begin(data, reply); reply.writeString(UUID.randomUUID().toString()); return true;
            case 25: begin(data, reply); reply.writeString(appName); return true;
            case 26: begin(data, reply); reply.writeString(iconUri); return true;
            case 27: begin(data, reply); reply.writeString(packageName); return true;
            case 33: begin(data, reply); pending(reply, playerIntent); return true;
            default: return super.onTransact(code, data, reply, flags);
        }
    }

    private static void begin(Parcel data, Parcel reply) {
        data.enforceInterface(DESCRIPTOR);
        reply.writeNoException();
    }

    private static void pending(Parcel reply, PendingIntent pi) {
        if (pi != null) {
            reply.writeInt(1);
            pi.writeToParcel(reply, 1);
        } else {
            reply.writeInt(0);
            reply.writeStrongBinder(null);
        }
    }
}
