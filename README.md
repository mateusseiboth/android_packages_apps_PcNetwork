# PcNetwork

The per-app network manager of LineageOS for PCs, in the spirit of a desktop application firewall. Layout and
behavior are the only reference; no code or assets come from other projects.

Per app it can block Wi-Fi, mobile data, Ethernet, VPN, every network, or the background only, and limit download
and upload speed. One more limit covers the whole device: every app, background work and system service together. A connection monitor shows which apps connect to which domains and addresses, how much they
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
  or hides the system apps. The list has one row per uid that holds `INTERNET`, system uids included: apps that
  share a uid are one row named after the group (*Android system* for `android.uid.system`, *Phone services*,
  *Media and downloads*...) with the launcher names of its apps on the second line, and the search finds a group
  by any of them (*System updates* finds *Android system*, the installer runs as the system uid). A limit on a
  group limits its apps together; the system refuses its per-app restrictions to uids that are not apps, so a
  group's page has only the speed limit.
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
- **Device limit**: one download and upload limit (KB/s) for all the traffic of the device, with a switch. Saving
  values turns it on; turning it off keeps them. An app's own limit still applies when it is lower.
- **Host names**: names that answer with an address the person types, like lines of `/etc/hosts` (a server on the
  network with a certificate for `nas.home`: the name must reach its LAN address). A form with the name and the
  address (IPv4 or IPv6) adds one, or saves the one picked from the list for editing; each row has *Edit* and
  *Remove*. The name and the address are checked before saving (letters, digits and hyphens per label; a real
  address), `localhost` and `ip6-localhost` stay the system's, and the same name and address twice is refused. Off
  by default: with no names the system's own hosts file is used.
- **VPN**: WireGuard tunnels, with no app to install. *Scan QR code* (the camera, or *Choose an image* for a
  screenshot of the code), *Import file* (a `.conf`) or *Add tunnel* open the editor: this computer's name, private key
  (*Generate*, with its public key to copy for the server), addresses, DNS, listen port and MTU; the apps (all, only
  these, all except these, picked from a list); and the peers (public key, preshared key, endpoint, allowed IPs,
  keepalive). Save checks the fields with WireGuard's own parser and says which one is wrong. In the list each tunnel
  has a switch; the one up shows its peers' last handshake and traffic; *Always on* picks the tunnel that comes up on
  its own, and *Block connections without VPN* keeps its apps off the internet while it is down. Off by default:
  nothing runs until a tunnel is added and switched on.

## What it reuses, and what it adds

| Feature | How | Where |
| --- | --- | --- |
| Block Wi-Fi, mobile data, VPN, all networks | LineageOS's own per-uid policy: `NetworkPolicyManager` `POLICY_REJECT_WIFI`, `_CELLULAR`, `_VPN`, `_ALL` (the same switches as Settings > App info > Mobile data & Wi-Fi). `ConnectivityService` keeps a uid off the networks of a rejected transport; `_ALL` is the firewall rule. The manager writes the bits it owns and leaves the others (Data Saver's) alone; Settings and the manager show the same state. | `PolicyGateway.kt`, `core/NetBlock.kt` |
| Block Ethernet | New `POLICY_REJECT_ETHERNET` (0x80000) next to those, in the same allowed-transports path. Needs the frameworks/base commit on branch `netmanager`. | frameworks/base `NetworkPolicyManager.java`, `NetworkPolicyManagerService.java` |
| Block in the background | The app's uid gets a `REJECT` while its process importance is below perceptible (`ActivityManager.addOnUidImportanceListener`), removed when it comes back to the screen. Works on every network, not only metered ones. | `NetworkEngine.kt`, `core/ShapingPlan.kt` |
| Bandwidth limit, per app and for the whole device | iptables and tc, applied by the system user's process, see below. | `core/ShapingPlan.kt`, `Shaper.kt`, `netapply/pc-netctl.sh` |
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
- **The whole device** (`core/GlobalLimit.kt`): upload is an HTB parent class `1:1` at the limit, with every
  app's class and a default class `1:2` (all other traffic, background and system services, and what tethered
  devices send) under it. Each child is guaranteed an even share of the parent and borrows up to its own ceiling
  (an app's ceiling is the lower of its limit and the global one), so together they never pass the global limit
  and the stricter one wins. Download is one shared `hashlimit` bucket (`pcnet_dl_all`, no hash mode) after the
  apps' rules, so a packet an app's rule lets through still counts toward the total. Traffic with the local
  networks (10/8, 172.16/12, 192.168/16, 169.254/16, multicast and broadcast; fe80::/10, fc00::/7, ff00::/8) goes
  to class `1:3` outside the parent and skips the download bucket, so file copies in the LAN, casting and
  loopback are not limited by it. An app's own limit still applies to its local traffic, as before.
- Limits are approximate (bursts of a second pass), and cover IPv4 and IPv6 (one restore file per family, since
  the local networks are addresses of one family). The download buckets of IPv4 and IPv6 are separate, so
  traffic over both at once can pass a download limit up to twice. Up to 4000 limited apps. An app that opened a connection through a VPN is limited on the tunnel's egress and
  the VPN app's own uid is not touched.
- The rules live in our own chains (`pcnet_out`, `pcnet_in`, `pcnet_bg`) with one jump each inserted at position
  1; netd's chains are never flushed. Reapplied at boot and whenever a network appears, goes or changes its
  interfaces (any network: VPNs, networks without internet, clat's stacked interface); every interface but
  loopback gets the queue tree again.

### Users (headless system user)

The device runs with a headless system user: the person is user 10 or later, and the manager's screens run there
in a second process of the app, as that user's system uid (1001000 for user 10). That uid is neither `system` nor in
its group, so it cannot open `/data/misc/pcnet` (system, 0770) nor write `/data/misc/pc-dnsfilter` (system, 0775),
and its process is not alive at boot. So:

- `Shaper.kt` runs only in the system user's process (persistent, alive from boot). It is the only one that writes
  the rules and starts `pc_netapply`, watches the networks and the apps' importance (the background block, for the
  uids of every user), and keeps what it applies in its own files (`files/shaping/user-<id>` per user, by uid, and
  `global.tsv`), so the limits are back at boot before anyone signs in.
- `DnsRuleWriter.kt` runs only there too: it is the only one that writes `app-rules.json`, with every user's domain
  rules in one file, keeps them in `files/domains/user-<id>` (by uid) and writes the file again at boot.
- `ShapingProvider.kt` (`singleUser`, exported, the system app id only) is the way in for the engine of every user,
  the system user's included: `set_rules` (the caller's user's rules by uid; uids of other users are dropped),
  `set_global`, `set_domains` (the caller's user's domain rules: uid -1 for every app, otherwise a full uid of that
  user; other users' uids are dropped), `get_state` (the global limit, whether the last apply worked and whether
  `app-rules.json` was written), `get_traffic` (the bytes each of the caller's user's uids sent and received;
  uids of other users read -1), and `openFile("snapshot")` for the monitor (a new snapshot, read only).
- Each user's `NetworkEngine` keeps that user's choices (`rules.tsv` by package, `domains.tsv`), resolves the uids
  in its own user and hands them over after each change, at start and after any package change (a reinstalled app
  has a new uid).

### Root side

The app cannot run iptables or tc, and SELinux forbids every app to read `/proc/net/tcp` and
`/proc/net/nf_conntrack`. So a small root script, `netapply/pc-netctl.sh`, runs as two oneshot init services
(`pc_netapply`, `pc_netsnap`, `netapply/pc-netctl.rc`), started by the app with `ctl.start` (the same pattern as
PcDisks' daemon). The app (its system user's process, `Shaper`) writes `rules.restore` (iptables),
`rules6.restore` (ip6tables), `classes.conf` and `version` in `/data/misc/pcnet` (0640, read by the script through
group system); the kernel loads the modules the rules ask for (the device's `pc-modprobe.sh`), and the script
restores the rules, sets up the queues and writes `status` (`<version> ok`). `classes.conf` is the HTB tree, one
line each: `root <default minor>`, then `inner|leaf <parent> <minor> <rate kbit> <ceil kbit>`, parents first; a
leaf gets `fq_codel` under it. For the monitor
it writes `snapshot` (the four socket tables and the connection tracking table).

### Connection monitor

- **Who and how much**: the socket tables give the uid of each socket; the connection tracking table (counters on:
  `nf_conntrack_acct=1`, set by the script) gives the bytes each way. They are joined by protocol and local port.
  Without conntrack the connected sockets are listed without byte counts.
- **Which domain**: the system user's process (`DnsListener`) adds an `INetdEventCallback` to system_server's
  `NetdEventListenerService` (`IIpConnectivityMetrics.addNetdEventCallback`, the `connmetrics` service), which is
  one of the DNS resolver's listeners and passes on every lookup with the app's uid, the name and the addresses.
  Only uid 1000 itself may add one, in one of three slots; ConnectivityService's slot has no other user (device
  policy's network logging and the network watchlist keep theirs). The resolver's own listener interface would mean
  binder calls with netd, which SELinux keeps from apps. The lookups are kept in a numbered list (`core/DnsFeed.kt`)
  and each user's engine reads its own users' (`get_dns`) before each reading of the connections. A connection to
  an address shows the name the same app got that address for. Apps that resolve names themselves (DNS over HTTPS
  inside the app) show the address only.
- **Rates**: `TrafficStats` per uid, read every 2.5 s while a screen is open. `NetworkStatsService.getUidStats`
  answers other uids only to uid 1000 exactly, so the system user's process reads them (`get_traffic`) for the
  screens of every user: the person's process runs as 1001000 (user 10) and got -1 for every app, which left the
  download, upload and *active now* cards at zero.
- **Cadence**: every 2.5 s while a screen is open, every 30 s in the background to keep the history (500 flows,
  kept in `history.tsv` in the app's files). A very short connection between two readings can be missed.

### Domain blocking

DNS filtering belongs to the ad blocker's component, so the manager does not touch the resolver, and only the ad
blocker binds the hosts file (host names reach it the same way, see Host names). The system user's process (`DnsRuleWriter`, see Users) writes `/data/misc/pc-dnsfilter/app-rules.json`
(temp file and rename) with the rules of every user merged; the ad blocker (PcAdBlock, system user) watches the
directory and rebuilds its hosts file 2 s after the file changes:

```json
{"version":1,"rules":[{"uid":-1,"domain":"example.com","action":"block"}]}
```

`uid` -1 is every app; any other `uid` is a full uid (1010123 for app id 10123 in user 10), never an app id, so
two users' apps do not collide. Subdomains are included. There is no per-app domain block: the ad blocker builds a
hosts file, which cannot tell which app asked, and ignores any uid but -1, so the screens only offer rules for
every app and today every `uid` is -1. A rule for every app from any user applies to the whole device (one hosts
file). The rules are also kept in each user's own files (`domains.tsv`), so they survive when the filter is not
there. If the system user's process refuses them or cannot write the file, the screen says so.

### Host names

The system resolver (DnsResolver in netd) reads `/system/etc/hosts` before any DNS server, on every lookup:
`explore_fqdn` calls `files_getaddrinfo`, which opens `_PATH_HOSTS` anew each time (`getaddrinfo.cpp`), and its
answers are not cached. So a new hosts file counts from the next lookup, with no reboot and with Private DNS on.
`/system` is read only, and the ad blocker already binds its own file over `/system/etc/hosts`; two binds on one
file would take each other off. So the ad blocker stays the only one that binds: the system user's process
(`HostNameWriter`) writes `/data/misc/pc-dnsfilter/host-names` (the stock localhost lines, then `address<TAB>name`
per entry; temp file and rename; removed when the list is empty), and PcAdBlock, which watches the folder, puts
those lines at the top of the hosts file it builds and binds, with ad blocking on (the names are also allowed, so a
block list cannot shadow them) or off (the file is then only those lines). The list is for the whole device: every
user's screens set it through `ShapingProvider` (`set_hosts` with `host_names`, a hosts file; `get_state` answers it back), and the
system user's process keeps its own copy (`files/host-names`) to write the shared file again if it goes missing.
The checks live in `core/HostNames.kt`; the system side checks again what it is given.

### New apps

`PcNetworkApp` is persistent (`android:persistent`), so the engine runs from boot. It listens for
`ACTION_PACKAGE_ADDED`; a package not in `known.txt` (taken on the first run) gets the defaults.

### WireGuard VPN

The tunnel is the kernel's WireGuard (`wireguard.ko`, built by the device's kernel config), not a userspace one, and
the app does not use `VpnService` (that gives a tun device, which the kernel's WireGuard cannot take). Instead:

- **Files**: each user's tunnels are wg-quick files in the system user's process' own storage
  (`files/wireguard/user-<id>/<name>.conf`, system uid only), read and written with WireGuard's own classes
  (`wireguard-config`: `com.wireguard.config` and `com.wireguard.crypto` of wireguard-android's tunnel library, our
  fork in `external/wireguard-android`). `files/wireguard/always-on` is `<user>\t<name>\t<lockdown 0|1>`.
- **Who does what** (`vpn/`): `TunnelController` runs only in the system user's process (it is the one that can
  write `/data/misc/pcnet` and is alive from boot); every user's screens reach it through `TunnelProvider`
  (`singleUser`, the system app id only, each user sees only its tunnels) with `TunnelClient`; `TunnelBoard` is the
  page's model. One tunnel at a time on the device.
- **Connecting**: the servers' names are resolved by the system user's process (uid 1000, outside the tunnel), then
  `pc-netctl.sh wgup` (root) loads the module, creates `wg0`, runs `wg setconf` (`external/wireguard-tools`) with
  `wg.conf` (written by `core/Tunnels.kt`, `WgFiles`; removed once read, it holds the private key), sets the MTU and
  the addresses from `wg.link`, and answers `<version> ok` in `wg.status`. `wgdown` removes the interface, `wgstat`
  writes `wg show wg0 dump` without its first line (the private key) to `wg.dump`.
- **The tunnel's own packets**: `FwMark = 0xe0000`, netd's protected-from-VPN bit (what `VpnService.protect()` sets)
  plus the system permission bits, with no network id: they match netd's rule for the default network
  (`RouteController::modifyDefaultNetwork` asks for the system permission) and skip the VPN's rules, so they leave
  through whichever network is the default and the tunnel roams with it.
- **The network** (`TunnelNetwork`): a `NetworkAgent` with `TRANSPORT_VPN`, `VpnTransportInfo(TYPE_VPN_OEM)` (the
  platform's type for VPNs that OEM code creates without `VpnService`), not bypassable, the uid ranges of the user
  (`core/Tunnels.kt`, `VpnUids`, the same ranges as `Vpn.addUserToRanges`, without the manager's own uid), the
  capabilities and `LinkProperties` the system's own VPNs get (`Vpn.agentConnect`, `Vpn.makeLinkProperties`): a route
  per allowed IP range, DNS and search domains, MTU, and an unreachable default route for a family the tunnel does not
  carry. It needs `NETWORK_FACTORY` (platform signature).
- **Apps**: `IncludedApplications` / `ExcludedApplications` of the file (WireGuard's Android app writes the same keys)
  become the uids of that user. Listed apps that are not installed are skipped; when none of the included ones is,
  the tunnel covers every app.
- **Always on and lockdown**: the tunnel marked always on connects when a default network comes (at boot too) and
  retries every 30 s while it fails. Lockdown is `ConnectivityManager.setRequireVpnForUids` over the tunnel's uids
  (what `Vpn.setVpnForcedLocked` calls for the platform's always-on VPN), kept in
  `files/wireguard/lockdown-applied` with the boot id, so a restart of the process does not add the ranges twice.
  Disconnecting by hand, or connecting another tunnel of the user, turns always on (and lockdown) off.
- **What the system does not show**: the VPN key in the status bar and Settings > Network & internet > VPN only
  know `VpnService` VPNs, so a connected tunnel has an ongoing notification (`TunnelNotice`, posted in the person's
  user) with Disconnect (`TunnelReceiver`). A Settings entry opening `org.lineageos.pcnetwork.action.VPN` is a
  proposal for the Settings owner.
- **QR codes**: zxing (`zxing-core`) on CameraX frames (the first camera, a laptop's webcam) or on an image; only a
  code that WireGuard's parser accepts ends the scan.

## SELinux

Labels and rules are in `sepolicy/private` (added to `SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS` by the device tree):
`pc_netctl` (domain of the script, enforcing: the network tools, netlink, module requests, `/proc/net` and the data folder), the script's
exec type, `pc_netctl_data_file` for `/data/misc/pcnet`, the `ctl.start` property type, and `system_app`'s access
to them, to the DNS resolver service and the binder calls both ways. SELinux forbids apps `proc_net_tcp_udp`
(a neverallow), which is why the root script reads it. Still open for an enforcing build: the DNS listener
(`IDnsResolver.registerEventListener` and the resolver's calls back) runs in the app, and AOSP's neverallows in
`netd.te` keep apps away from the resolver's binder; it has to move into system_server or another domain they allow.

## Build

`PcNetwork` is in the device's `PRODUCT_PACKAGES`. The Ethernet block needs frameworks/base with the
`POLICY_REJECT_ETHERNET` commit; the rest works on the stock framework (Ethernet just has no effect there). The
app is platform-signed, privileged, `android.uid.system`, with its permissions in
`etc/privapp-permissions-pcnetwork.xml`. Its Android.bp depends on `dnsresolver_aidl_interface-V17-java` and
`netd_event_listener_interface-lateststable-java` (the interfaces `ConnectivityService` uses). The VPN page needs
`wireguard-config` (`external/wireguard-android`), `wg` (`external/wireguard-tools`, in `required`), `zxing-core` and
CameraX; both WireGuard forks are in the device's `local_manifest.xml`.

## Checks without a build

`tools/typecheck.sh` compiles `core/` and `src/` with the tree's Kotlin compiler against `framework.jar` and the
coroutines jar of a previous build (`PCNETWORK_JARS=<dir>`), with Java stubs for the mainline classes the jar
lacks (`tools/stubs`). The host names core (checks, the file and its writer) has host tests: `core/run_tests.sh` (JUnit,
the tree's Kotlin compiler; `ANDROID_BUILD_TOP=<tree>` from a worktree), the same as the `PcNetworkCoreTests` module.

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
6. System apps: *Show system apps*, search *System updates*: the *Android system* row shows it. Its page has only the
   speed limit; set 300 KB/s download and check for updates with a download running (`iptables -t mangle -S
   pcnet_out` has the rule for uid 1001000 when the person is user 10).
7. Device limit: Device limit > 500 KB/s download, 100 KB/s upload. A download in any app and a speed test settle
   near them; an app with 200 KB/s keeps 200. `tc -s class show dev eth0` shows `1:1` at 800 kbit and `1:2`;
   `iptables -t mangle -S pcnet_in` ends with the `pcnet_dl_all` rule. A copy to a LAN address (`adb push` over
   the network, a share in Files) is not limited. Reboot without signing in: `tc qdisc show dev eth0` has the
   tree again. Switch Wi-Fi and Ethernet: the new interface gets it too.
8. Monitor: Activity > Now lists the browser's connections with domains; Lookups lists the names. `adb logcat -s
   pc-netctl PcNetwork` shows the script's result. Tap a row > Block for all apps (as user 10) and check
   `adb shell cat /data/misc/pc-dnsfilter/app-rules.json` (owner system, uid -1) and
   `adb shell cat /data/user_de/0/org.lineageos.pcnetwork/files/domains/user-10`; with Ad blocking on, after about 2 s
   the domain is in `/data/misc/pc-dnsfilter/hosts` and `ping` gets 0.0.0.0.
9. New apps: set *New apps* > Block mobile data, install an APK (`adb install`), open its page: the switch is on.
10. Rates (as user 10): open Apps with a download running in the browser. *Active now* counts it, *Download* and
   *Upload* show the speed with a moving line, the browser is under *Now* with its speed, and its page shows it too.
11. WireGuard: on a Linux machine with `wg` (or a provider's config), make a server and a client config; VPN >
   Import file with the client's `.conf` (or Scan QR code with `qrencode -t ansiutf8 < client.conf`). Switch it on:
   *Connected*, a notification, the peer's handshake appears within seconds. `adb shell su -c 'wg show'`,
   `adb shell su -c 'ip rule'` (the VPN's uid range rules for user 10), `adb shell dumpsys connectivity | grep -B2 -A8
   'VPN'` (TYPE_VPN_OEM, the uid ranges), and a browser shows the server's address on an "what is my IP" page.
   Apps: *Only these* with the browser, reconnect: only the browser goes through. Always on + Block connections
   without VPN, stop the server: the browser has no internet, other apps of *Only these* neither; reboot: it connects
   again before anyone signs in (`logcat -s PcNetworkVpn pc-netctl`). Disconnect from the notification.
12. Host names (as user 10, ad blocking off): Host names > `nas.test`, `10.0.2.2` > Add.
   `adb shell cat /data/misc/pc-dnsfilter/host-names` has the two stock lines and `10.0.2.2	nas.test`; after about
   2 s `adb shell cat /system/etc/hosts` shows the same and `adb shell mount | grep etc/hosts` the bind.
   `adb shell ping -c1 nas.test` pings 10.0.2.2 (the host, where a web server with a certificate for nas.test runs),
   and Files connects to `https://nas.test`. Turn Ad blocking on: the name still resolves and the file is the big
   one with the line on top. Edit the entry to `10.0.2.3`: `ping` follows with no reboot. Remove it: with Ad blocking
   off, `/system/etc/hosts` is the two-line system file again and `nas.test` does not resolve.

## Not verified without a build

The Soong module graph and the AIDL Java libraries' visibility, the init service start and the script on a real
kernel (module names, iptables `-w` and `-C`, `--hashlimit-burst 32kb`, `tc` options), the DNS listener
registration and the callback binder call under SELinux, `addOnUidImportanceListener`'s permission,
`ctl.start` from the system app, and everything about the Ethernet transport in `ConnectivityService`. For
WireGuard: `ConnectivityService` taking a VPN `NetworkAgent` from this app (and the uid ranges), the `0xe0000` mark
against netd's rules on this release, `setRequireVpnForUids` from the system app, `wg` built from our fork, and the
camera through CameraX as the system uid.

## Files

- `core/`: `HostNames` (host names, their checks, the file and its writer; tests in `core/tests`), `NetBlock`, `AppRule` and its codec, `GlobalLimit` and the codecs the shaper keeps, `DomainRules`,
  `ShapingPlan`, `NetParsers`, `DnsLog`, `Flows`, `Tunnels` (names, uid ranges, the root script's WireGuard files,
  the peers' status) and `TunnelDraft` (the editor's fields as a wg-quick file).
- `src/`: `NetworkEngine` (brain, every user), `Shaper`, `DnsRuleWriter`, `HostNameWriter` and `ShapingProvider` (system user),
  `ShapingClient`, `PolicyGateway`, `NetCtl`, `DnsListener`, `RuleStore`, `AppCatalog`, `ui/`; `vpn/` the WireGuard
  tunnels (`TunnelController`, `TunnelStore`, `TunnelNetwork`, `TunnelProvider` on the system user's side,
  `TunnelClient`, `TunnelBoard`, `TunnelConfigs`, `TunnelDrafts`, `TunnelNotice`).
- `netapply/`: the root script and its init rc. `sepolicy/private/`: the policy. `etc/`: privileged permissions.
