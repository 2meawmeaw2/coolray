package ecarx.xsf.mediacenter;

import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

/**
 * ecarx.xsf.mediacenter.IMusicClient: the media center calls this when the driver uses the
 * car's media card or the steering-wheel media keys while a relayed app is the source.
 */
public final class MusicClient extends Binder {
    public static final String DESCRIPTOR = "ecarx.xsf.mediacenter.IMusicClient";
    private static final String TAG = "VoiceMusicClient";

    /** What the relay does with the car's commands. */
    public interface Controls {
        void playPause();

        void next();

        void previous();

        /** true = fast-forward, false = rewind; called again while the key is held. */
        void seek(boolean forward);

        PlaybackInfo current();
    }

    private final Controls controls;

    public MusicClient(Controls controls) { this.controls = controls; }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            if (reply != null) reply.writeString(DESCRIPTOR);
            return true;
        }
        Log.d(TAG, "car command " + code);
        switch (code) {
            case 1:                 // onPlay
            case 2:                 // onPause: the car sends both as a toggle
                data.enforceInterface(DESCRIPTOR);
                controls.playPause();
                break;
            case 3:                 // onNext
                data.enforceInterface(DESCRIPTOR);
                controls.next();
                break;
            case 4:                 // onPrevious
            case 18:                // onReplay
                data.enforceInterface(DESCRIPTOR);
                controls.previous();
                break;
            case 5:                 // onForward
            case 6:                 // onRewind
                data.enforceInterface(DESCRIPTOR);
                controls.seek(code == 5);
                break;
            case 10:                // getMusicPlaybackInfo
                data.enforceInterface(DESCRIPTOR);
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeStrongBinder(controls.current());
                }
                return true;
            default:
                return super.onTransact(code, data, reply, flags);
        }
        if (reply != null) {
            reply.writeNoException();
            reply.writeInt(1);
        }
        return true;
    }
}
