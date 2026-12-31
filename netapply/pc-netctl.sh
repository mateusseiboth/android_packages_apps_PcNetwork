#!/system/bin/sh
# Root side of the network manager (PcNetwork), started by init (pc-netctl.rc) when the app asks:
#   pc-netctl.sh apply   puts the firewall rules and the egress queues from /data/misc/pcnet in place
#   pc-netctl.sh snap    writes the socket table and the connection tracking table to /data/misc/pcnet/snapshot
#   pc-netctl.sh wgup    sets up the WireGuard interface from wg.conf and wg.link (the VPN page), answers in wg.status
#   pc-netctl.sh wgdown  removes the WireGuard interface, answers in wg.status
#   pc-netctl.sh wgstat  writes the peers' status (wg show dump, without the private key) to wg.dump
# The app cannot read /proc/net/tcp or nf_conntrack itself (SELinux forbids it to every app), and it cannot
# run iptables or tc.
D=/data/misc/pcnet
# No modprobe here: the modules the rules need (xt_*, ipt_REJECT, nf_conntrack, sch_htb, sch_fq_codel, wireguard) are
# loaded by the kernel itself when iptables, tc and ip ask for them (request_module, run through the device's
# pc-modprobe.sh). This script runs in a platform SELinux domain, which may not read /vendor/lib/modules.

log() { /system/bin/log -t pc-netctl "$@"; }

# Puts FILE.tmp in place as FILE, readable by the app (system). init starts this script with umask 077, so a
# file it writes is root-only, and the app crashed reading the snapshot (issue #78).
publish() {
    chown root:system "$1.tmp" && chmod 0640 "$1.tmp" && mv "$1.tmp" "$1"
}

# Byte counters of the connection tracking table (the snapshot's traffic columns). The sysctl is there once
# nf_conntrack is loaded: the rules' connmark and conntrack matches load it.
enable_counters() {
    echo 1 > /proc/sys/net/netfilter/nf_conntrack_acct 2>/dev/null
}

hook() {
    "$1" -w -t "$2" -C "$3" -j "$4" 2>/dev/null || "$1" -w -t "$2" -I "$3" 1 -j "$4"
}

# One restore file per IP family: the global limit names local networks, and an address of one family is an
# error for the other tool.
restore_file() {
    case "$1" in
        iptables) echo $D/rules.restore ;;
        ip6tables) echo $D/rules6.restore ;;
    esac
}

apply_tables() {
    [ -s $D/rules.restore ] || return 0
    for tool in iptables ip6tables; do
        "${tool}-restore" -w -n < "$(restore_file "$tool")" || return 1
        hook "$tool" mangle PREROUTING pcnet_in || return 1
        hook "$tool" mangle POSTROUTING pcnet_out || return 1
        hook "$tool" filter OUTPUT pcnet_bg || return 1
    done
}

# Shell variables are global: each function below keeps names of its own.
# classes.conf (core/ShapingPlan.kt, buildClasses): "root <default minor>", then one class per line,
# "inner|leaf <parent> <minor> <rate kbit> <ceil kbit>", parents first; a leaf gets fq_codel under it.
add_class() {
    dev=$1 kind=$2 parent=$3 minor=$4 rate=$5 ceil=$6
    /system/bin/tc class add dev "$dev" parent "$parent" classid 1:$minor htb rate ${rate}kbit ceil ${ceil}kbit || return 1
    [ "$kind" = leaf ] || return 0
    /system/bin/tc qdisc add dev "$dev" parent 1:$minor handle $minor: fq_codel
}

shape_device() {
    dev=$1
    /system/bin/tc qdisc del dev "$dev" root 2>/dev/null
    [ -s $D/classes.conf ] || return 0
    dev_status=0
    while read -r kind a b c d e; do
        case "$kind" in
            root) /system/bin/tc qdisc add dev "$dev" root handle 1: htb default "$a" || return 1 ;;
            inner|leaf) add_class "$dev" "$kind" "$a" "$b" "$c" "$d" || dev_status=1 ;;
        esac
    done < $D/classes.conf
    return $dev_status
}

# Every interface but loopback: an app's packets leave through whichever one the route picks, and through
# the VPN's tunnel before the VPN app's own socket.
apply_queues() {
    queues_status=0
    for path in /sys/class/net/*; do
        dev=${path##*/}
        [ "$dev" = lo ] && continue
        shape_device "$dev" || queues_status=1
    done
    return $queues_status
}

apply() {
    version=$(cat $D/version 2>/dev/null)
    result=ok
    apply_tables || result=tables
    enable_counters
    apply_queues || result="$result queues"
    echo "$version $result" > $D/status.tmp && publish $D/status
    log "version $version: $result"
}

dump_proc() {
    echo "#$1"
    head -n "$3" "$2" 2>/dev/null
}

snap() {
    enable_counters
    {
        dump_proc tcp /proc/net/tcp 4000
        dump_proc tcp6 /proc/net/tcp6 4000
        dump_proc udp /proc/net/udp 4000
        dump_proc udp6 /proc/net/udp6 4000
        dump_proc conntrack /proc/net/nf_conntrack 6000
    } > $D/snapshot.tmp && publish $D/snapshot
}

# WireGuard: the kernel's interface (drivers/net/wireguard, a module in /vendor/lib/modules), set up from the files
# the app wrote (core/Tunnels.kt, WgFiles). The app then hands the interface to the system as a VPN network.
WG=wg0
WG_TOOL=/system_ext/bin/wg

# wg.link: "mtu N", then "addr4 A/N" or "addr6 A/N" per address. New interfaces start with IPv6 off.
wg_link() {
    while read -r kind value; do
        case "$kind" in
            mtu) /system/bin/ip link set dev $WG mtu "$value" || return 1 ;;
            addr4) /system/bin/ip -4 addr add "$value" dev $WG || return 1 ;;
            addr6)
                echo 0 > /proc/sys/net/ipv6/conf/$WG/disable_ipv6
                /system/bin/ip -6 addr add "$value" dev $WG nodad || return 1
                ;;
        esac
    done < $D/wg.link
}

# Prints ok, or the step that failed.
wg_setup() {
    /system/bin/ip link del $WG 2>/dev/null
    /system/bin/ip link add $WG type wireguard || { echo link; return; }
    $WG_TOOL setconf $WG $D/wg.conf || { echo config; return; }
    wg_link || { echo address; return; }
    /system/bin/ip link set dev $WG up || { echo up; return; }
    echo ok
}

wg_answer() {
    echo "$(cat $D/wg.version 2>/dev/null) $1" > $D/wg.status.tmp && publish $D/wg.status
    log "wireguard $2: $1"
}

# wg.conf holds the private key: it goes as soon as the kernel has it.
wgup() {
    result=$(wg_setup)
    rm -f $D/wg.conf
    [ "$result" = ok ] || /system/bin/ip link del $WG 2>/dev/null
    wg_answer "$result" up
}

wgdown() {
    /system/bin/ip link del $WG 2>/dev/null
    wg_answer ok down
}

# The first line of the dump is the interface's, with its private key.
wgstat() {
    $WG_TOOL show $WG dump 2>/dev/null | sed 1d > $D/wg.dump.tmp && publish $D/wg.dump
}

case "$1" in
    apply) apply ;;
    snap) snap ;;
    wgup) wgup ;;
    wgdown) wgdown ;;
    wgstat) wgstat ;;
    *) exit 1 ;;
esac
