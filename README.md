# PcNetwork

The per-app network manager of LineageOS for PCs, in the spirit of a desktop application firewall. Layout and
behavior are the only reference; no code or assets come from other projects.

Per app it can block Wi-Fi, mobile data, Ethernet, VPN, every network, or the background only, and limit download
and upload speed. A connection monitor shows which apps connect to which domains and addresses, how much they
sent and received, and the recent history; from a connection (or a lookup) a domain is blocked for
every app. New apps can start with defaults (for example blocked on mobile data).

Reach it from **Settings > Network & internet > Network manager**, from the **Network manager** row on each app's
info page, or from its own launcher entry.

## Screens

A sidebar on the left (a rail of icons when the window is narrow) switches between the pages; every page has a
big header with its icon, a row of summary cards with large numbers, and its content on rounded cards. The
colors follow the system's wallpaper palette, light or dark.

- **Apps**: summary cards (apps active now, apps with restrictions, total download and upload per second with a
  small trend line), then one list: a search field, the apps using the network right now (with their live
  download and upload) on top, then all apps. Each row has the app's icon, its name and package, and a colored
  label with its restrictions; the section titles stay on top while the list scrolls. A chip in the header shows
  or hides the system apps.
- **An app**: its icon, name and restriction label in the header, its current download, upload and open
  connections, then the six switches (Wi-Fi, mobile data, Ethernet, VPN, all networks, background), the
  bandwidth limit (download and upload in KB/s, empty is no limit) and the app's connections (click one to
  block its domain for all apps), in two columns on a wide window.
- **Activity**: summary cards (open connections, apps connected, lookups, failed lookups) and a segmented switch
  for *Now* (open connections), *History* (finished ones) and *Lookups* (the names apps resolved). Connection
  rows show the app's icon, the domain (or address and port), the app and protocol, and the bytes sent and
  received in right-aligned columns under a header that stays on top.
- **New apps**: the restrictions apps installed from now on start with, and the domains blocked for every app,
  side by side. Apps already installed when the manager first ran keep what they have.

## What it reuses, and what it adds

| Feature | How | Where |
| --- | --- | --- |
| Block Wi-Fi, mobile data, VPN, all networks | LineageOS's own per-uid policy: `NetworkPolicyManager` `POLICY_REJECT_WIFI`, `_CELLULAR`, `_VPN`, `_ALL` (the same switches as Settings > App info > Mobile data & Wi-Fi). `ConnectivityService` keeps a uid off the networks of a rejected transport; `_ALL` is the firewall rule. The manager writes the bits it owns and leaves the others (Data Saver's) alone; Settings and the manager show the same state. | `PolicyGateway.kt`, `core/NetBlock.kt` |
| Block Ethernet | New `POLICY_REJECT_ETHERNET` (0x80000) next to those, in the same allowed-transports path. Needs the frameworks/base commit on branch `netmanager`. | frameworks/base `NetworkPolicyManager.java`, `NetworkPolicyManagerService.java` |
| Block in the background | The app's uid gets a `REJECT` while its process importance is below perceptible (`ActivityManager.addOnUidImportanceListener`), removed when it comes back to the screen. Works on every network, not only metered ones. | `NetworkEngine.kt`, `core/ShapingPlan.kt` |
| Bandwidth limit | iptables and tc, see below. | `core/ShapingPlan.kt`, `netapply/pc-netctl.sh` |
| Connection monitor | Socket table + connection tracking + DNS lookup events, see below. | `core/Flows.kt`, `core/NetParsers.kt`, `DnsListener.kt` |
| Domain blocking | Rules file for the DNS filter, see below. | `core/DomainRules.kt` |

Blocking Wi-Fi and mobile data together is what the framework calls a VPN lockdown (`POLICY_LOCKDOWN_VPN`): the
app then gets only a VPN, so Ethernet is closed too. Use *Block all networks* for no network at all.

## Technical decisions

### Blocking

No second firewall: Wi-Fi, mobile, VPN and "all" go through `NetworkPolicyManager`, so the system's own enforcement
(and Settings) stay the single source of truth. Ethernet needed one constant in frameworks/base because the system
had none for it.

### Bandwidth limits

The kernel (`kernel/pc.config`, Fedora's config) has netfilter `xt_owner`, `xt_CLASSIFY`, `xt_CONNMARK`,
`xt_hashlimit`, `sch_htb`, `fq_codel` and conntrack, and the image has `iptables`, `ip6tables` and `tc`. There is
no per-uid shaping in the Connectivity module's BPF programs (`bpf/progs/netd.c` only counts and filters), so the
limits use what the kernel has:

- **Upload**: the packets of the app's sockets (`-m owner --uid-owner`) get an HTB class in mangle POSTROUTING
  (`-j CLASSIFY --set-class 1:minor`); every interface but loopback gets an HTB root with one class per limited
  app (rate = ceil = the limit) and `fq_codel` under it. This is real shaping: packets wait in the queue.
- **Download**: the interface does not know the owner of an incoming packet. The same owner rule stamps the app's
  connection (`-j CONNMARK --set-xmark`, bits 20 to 31 of the connection mark, so the firewall mark that
  routing uses is untouched), and in mangle PREROUTING the replies of marked connections are dropped above the
  rate with `-m hashlimit --hashlimit-above`. This is policing: TCP reads the drops as congestion and slows down
  to about the rate, UDP just loses packets.
- Limits are approximate (bursts of a second pass), and cover IPv4 and IPv6 (one restore file for both tools).
  Up to 4000 limited apps. An app that opened a connection through a VPN is limited on the tunnel's egress and
  the VPN app's own uid is not touched.
- The rules live in our own chains (`pcnet_out`, `pcnet_in`, `pcnet_bg`) with one jump each inserted at position
  1; netd's chains are never flushed. Reapplied at boot and whenever a network appears or goes.

### Root side

The app cannot run iptables or tc, and SELinux forbids every app to read `/proc/net/tcp` and
`/proc/net/nf_conntrack`. So a small root script, `netapply/pc-netctl.sh`, runs as two oneshot init services
(`pc_netapply`, `pc_netsnap`, `netapply/pc-netctl.rc`), started by the app with `ctl.start` (the same pattern as
PcDisks' daemon). The app writes `rules.restore`, `classes.conf` and `version` in `/data/misc/pcnet`; the script
loads the modules, restores the rules, sets up the queues and writes `status` (`<version> ok`). For the monitor
it writes `snapshot` (the four socket tables and the connection tracking table).

### Connection monitor

- **Who and how much**: the socket tables give the uid of each socket; the connection tracking table (counters on:
  `nf_conntrack_acct=1`, set by the script) gives the bytes each way. They are joined by protocol and local port.
  Without conntrack the connected sockets are listed without byte counts.
- **Which domain**: `DnsListener` registers an `INetdEventListener` with the DNS resolver
  (`IDnsResolver.registerEventListener`; the resolver keeps a set of listeners and reports every lookup with the
  app's uid, the name and the addresses, so this does not fight `ConnectivityService`'s listener). A connection
  to an address shows the name the same app got that address for. Apps that resolve names themselves (DNS over
  HTTPS inside the app) show the address only.
- **Rates**: `TrafficStats` per uid, read every 2.5 s while a screen is open.
- **Cadence**: every 2.5 s while a screen is open, every 30 s in the background to keep the history (500 flows,
  kept in `history.tsv` in the app's files). A very short connection between two readings can be missed.

### Domain blocking

DNS filtering belongs to the ad blocker's component, so the manager does not touch the resolver or the hosts
file. It writes `/data/misc/pc-dnsfilter/app-rules.json` (temp file and rename):

```json
{"version":1,"rules":[{"uid":10123,"domain":"example.com","action":"block"}]}
```

`uid` is always -1 (every app); subdomains are included. There is no per-app domain block: the ad blocker
builds a hosts file, which cannot tell which app asked, and ignores any other uid, so the manager does not offer
it. The rules are also kept in the app's own files
(`domains.tsv`), so they survive when the filter is not there. If the file cannot be written the screen says so.
**What applies the rules is the DNS filter**: until it reads this file and filters per uid, a blocked domain has no
effect.

### New apps

`PcNetworkApp` is persistent (`android:persistent`), so the engine runs from boot. It listens for
`ACTION_PACKAGE_ADDED`; a package not in `known.txt` (taken on the first run) gets the defaults.

## SELinux

Labels and rules are in `sepolicy/private` (added to `SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS` by the device tree):
`pc_netctl` (domain of the script, permissive for now, with the list of what enforcing will need), the script's
exec type, `pc_netctl_data_file` for `/data/misc/pcnet`, the `ctl.start` property type, and `system_app`'s access
to them, to the DNS resolver service and the binder calls both ways. SELinux forbids apps `proc_net_tcp_udp`
(a neverallow), which is why the root script reads it.

## Build

`PcNetwork` is in the device's `PRODUCT_PACKAGES`. The Ethernet block needs frameworks/base with the
`POLICY_REJECT_ETHERNET` commit; the rest works on the stock framework (Ethernet just has no effect there). The
app is platform-signed, privileged, `android.uid.system`, with its permissions in
`etc/privapp-permissions-pcnetwork.xml`. Its Android.bp depends on `dnsresolver_aidl_interface-V17-java` and
`netd_event_listener_interface-lateststable-java` (the interfaces `ConnectivityService` uses).

## Checks without a build

`tools/typecheck.sh` compiles `core/` and `src/` with the tree's Kotlin compiler against `framework.jar` and the
coroutines jar of a previous build (`PCNETWORK_JARS=<dir>`), with Java stubs for the mainline classes the jar
lacks (`tools/stubs`). The owner asked for no tests in this project.

## Testing in the VM (step by step)

1. Build and boot the VM. `adb shell dumpsys package org.lineageos.pcnetwork | grep -i persistent` and
   `adb shell ls -l /data/misc/pcnet` (the folder exists after boot).
2. Settings > Network & internet > Network manager opens the manager; Settings > Apps > any app > Network manager
   opens that app's page.
3. Block: open an app with network (Chromium), switch *Block Wi-Fi*, load a page (fails). `adb shell dumpsys
   netpolicy | grep -A2 <uid>` shows the policy. Same for *Block Ethernet* (the VM's network is Ethernet-like:
   check `dumpsys connectivity` for the transport) and *Block all networks*.
4. Background: *Block in the background* on a browser, leave it, `adb shell ping`-like traffic from the app stops
   (`adb shell iptables -t filter -S pcnet_bg` lists the REJECT rule while it is in the background).
5. Limits: set 200 KB/s download on the browser, download a large file; the speed settles near 200 KB/s
   (`adb shell iptables -t mangle -S pcnet_in`, `adb shell tc -s class show dev eth0`). Upload: set 100 KB/s and
   upload to a speed test.
6. Monitor: Activity > Now lists the browser's connections with domains; Lookups lists the names. `adb logcat -s
   pc-netctl PcNetwork` shows the script's result. Tap a row > Block for this app / for all apps and check
   `adb shell cat /data/misc/pc-dnsfilter/app-rules.json`.
7. New apps: set *New apps* > Block mobile data, install an APK (`adb install`), open its page: the switch is on.

## Not verified without a build

The Soong module graph and the AIDL Java libraries' visibility, the init service start and the script on a real
kernel (module names, iptables `-w` and `-C`, `--hashlimit-burst 32kb`, `tc` options), the DNS listener
registration and the callback binder call under SELinux, `addOnUidImportanceListener`'s permission,
`ctl.start` from the system app, and everything about the Ethernet transport in `ConnectivityService`.

## Files

- `core/`: `NetBlock`, `AppRule` and its codec, `DomainRules`, `ShapingPlan`, `NetParsers`, `DnsLog`, `Flows`.
- `src/`: `NetworkEngine` (brain), `PolicyGateway`, `NetCtl`, `DnsListener`, `RuleStore`, `AppCatalog`, `ui/`.
- `netapply/`: the root script and its init rc. `sepolicy/private/`: the policy. `etc/`: privileged permissions.
