#!/system/bin/sh
# Root side of the network manager (PcNetwork), started by init (pc-netctl.rc) when the app asks:
#   pc-netctl.sh apply   puts the firewall rules and the egress queues from /data/misc/pcnet in place
#   pc-netctl.sh snap    writes the socket table and the connection tracking table to /data/misc/pcnet/snapshot
# The app cannot read /proc/net/tcp or nf_conntrack itself (SELinux forbids it to every app), and it cannot
# run iptables or tc.
D=/data/misc/pcnet
MODULES=/vendor/lib/modules

log() { /system/bin/log -t pc-netctl "$@"; }

# Puts FILE.tmp in place as FILE, readable by the app (system). init starts this script with umask 077, so a
# file it writes is root-only, and the app crashed reading the snapshot (issue #78).
publish() {
    chown root:system "$1.tmp" && chmod 0640 "$1.tmp" && mv "$1.tmp" "$1"
}

load_modules() {
    for module in "$@"; do
        /system/bin/modprobe -q -d $MODULES "$module" 2>/dev/null
    done
}

# Byte counters of the connection tracking table (the snapshot's traffic columns).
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
    load_modules nf_conntrack xt_owner xt_CONNMARK xt_connmark xt_CLASSIFY xt_hashlimit ipt_REJECT ip6t_REJECT sch_htb
    enable_counters
    result=ok
    apply_tables || result=tables
    apply_queues || result="$result queues"
    echo "$version $result" > $D/status.tmp && publish $D/status
    log "version $version: $result"
}

dump_proc() {
    echo "#$1"
    head -n "$3" "$2" 2>/dev/null
}

snap() {
    load_modules nf_conntrack
    enable_counters
    {
        dump_proc tcp /proc/net/tcp 4000
        dump_proc tcp6 /proc/net/tcp6 4000
        dump_proc udp /proc/net/udp 4000
        dump_proc udp6 /proc/net/udp6 4000
        dump_proc conntrack /proc/net/nf_conntrack 6000
    } > $D/snapshot.tmp && publish $D/snapshot
}

case "$1" in
    apply) apply ;;
    snap) snap ;;
    *) exit 1 ;;
esac
