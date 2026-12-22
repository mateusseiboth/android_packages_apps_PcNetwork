package android.net;
public class ConnectivityManager {
    public static class NetworkCallback {
        public void onAvailable(Network network) {}
        public void onLost(Network network) {}
        public void onLinkPropertiesChanged(Network network, LinkProperties linkProperties) {}
    }
    public void registerNetworkCallback(NetworkRequest request, NetworkCallback callback) {}
}
