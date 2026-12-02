package android.net;
public interface IDnsResolver extends android.os.IInterface {
    void registerEventListener(android.net.metrics.INetdEventListener listener) throws android.os.RemoteException;
    abstract class Stub extends android.os.Binder implements IDnsResolver {
        public static IDnsResolver asInterface(android.os.IBinder binder) { return null; }
    }
}
