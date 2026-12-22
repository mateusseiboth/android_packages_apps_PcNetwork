package android.net.metrics;
public interface INetdEventListener extends android.os.IInterface {
    int VERSION = 1;
    String HASH = "";
    int getInterfaceVersion();
    String getInterfaceHash();
    void onDnsEvent(int netId, int eventType, int returnCode, int latencyMs, String hostname, String[] ipAddresses, int ipAddressesCount, int uid);
    void onPrivateDnsValidationEvent(int netId, String ipAddress, String hostname, boolean validated);
    void onConnectEvent(int netId, int error, int latencyMs, String ipAddr, int port, int uid);
    void onWakeupEvent(String prefix, int uid, int ethertype, int ipNextHeader, byte[] dstHw, String srcIp, String dstIp, int srcPort, int dstPort, long timestampNs);
    void onTcpSocketStatsEvent(int[] networkIds, int[] sentPackets, int[] lostPackets, int[] rttUs, int[] sentAckDiffMs);
    void onNat64PrefixEvent(int netId, boolean added, String prefixString, int prefixLength);
    abstract class Stub extends android.os.Binder implements INetdEventListener { public android.os.IBinder asBinder() { return this; } }
}
