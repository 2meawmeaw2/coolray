package ecarx.xsf.mediacenter;

import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Client side of ECARX's ecarx.xsf.mediacenter.IMediaCenterSvc, the service behind the car's
 * media card and steering-wheel media keys. Hand-written like the Russian app's: only the
 * calls the relay needs, with the service's own transaction codes.
 */
public final class MediaCenterSvc {
    public static final String DESCRIPTOR = "ecarx.xsf.mediacenter.IMediaCenterSvc";
    static final int REGISTER_IN_MUSIC = 19, UNREGISTER = 4, REQUEST_PLAY = 5,
            UPDATE_PLAYBACK_STATE = 6, UPDATE_SOURCE_TYPE = 8, UPDATE_PROGRESS = 10;

    private final IBinder remote;

    public MediaCenterSvc(IBinder remote) { this.remote = remote; }

    public boolean alive() { return remote.pingBinder(); }

    /** Returns the client token binder, or null when the service refuses the package. */
    public IBinder registerInMusic(String pkg, IBinder client) throws RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESCRIPTOR);
            d.writeString(pkg);
            d.writeStrongBinder(client);
            remote.transact(REGISTER_IN_MUSIC, d, r, 0);
            r.readException();
            return r.readStrongBinder();
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    public boolean unregister(IBinder token) throws RemoteException {
        return call(UNREGISTER, token, null, null, null);
    }

    public boolean requestPlay(IBinder token) throws RemoteException {
        return call(REQUEST_PLAY, token, null, null, null);
    }

    public boolean updatePlaybackState(IBinder token, IBinder info) throws RemoteException {
        return call(UPDATE_PLAYBACK_STATE, token, info, null, null);
    }

    public boolean updateSourceType(IBinder token, int type) throws RemoteException {
        return call(UPDATE_SOURCE_TYPE, token, null, type, null);
    }

    public boolean updateProgress(IBinder token, long ms) throws RemoteException {
        return call(UPDATE_PROGRESS, token, null, null, ms);
    }

    private boolean call(int code, IBinder token, IBinder binderArg, Integer intArg, Long longArg) throws RemoteException {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(DESCRIPTOR);
            d.writeStrongBinder(token);
            if (binderArg != null) d.writeStrongBinder(binderArg);
            if (intArg != null) d.writeInt(intArg);
            if (longArg != null) d.writeLong(longArg);
            remote.transact(code, d, r, 0);
            r.readException();
            return r.readInt() != 0;
        } finally {
            d.recycle();
            r.recycle();
        }
    }
}
