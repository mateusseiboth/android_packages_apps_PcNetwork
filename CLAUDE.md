# PcNetwork: notes for agents

- No Android build here (`m`, `lunch`, soong, ninja): never, and never on the build machine. Check with
  `tools/typecheck.sh` (needs `PCNETWORK_JARS=<dir with framework.jar and kotlinx_coroutines.jar>` when `out/`
  has none). Keep JVMs at -Xmx1.5g or less.
- The owner asked for no tests in this project (overrides the global TDD rule), except the host names core, which
  was asked with tests (`core/tests`, `core/run_tests.sh`). Keep the pure logic in `core/` anyway; `src/` reads the
  device and draws.
- Names start with an English verb or prefix (`is`, `has`, `on`, `find`, `build`, `apply`), never a Portuguese
  one. Tables and strategy objects over if/else chains (`TOGGLES`, `TABS`, `VIEWS`).
- Blocks reuse `NetworkPolicyManager` uid policies (`core/NetBlock.kt` mirrors the `POLICY_REJECT_*` values;
  `POLICY_REJECT_ETHERNET` is our frameworks/base commit). Do not add a second firewall for them. Bandwidth and
  the background block are iptables/tc rules built in `core/ShapingPlan.kt` and applied by `netapply/pc-netctl.sh`.
- The app cannot read `/proc/net/tcp` (SELinux neverallow) or run iptables/tc: anything that needs them goes
  through `pc-netctl.sh` (`ctl.start pc_netapply` / `pc_netsnap`, files in `/data/misc/pcnet`).
- Headless system user: the screens run in the person's user (uid 1001000 for user 10), which cannot open
  `/data/misc/pcnet` nor write `/data/misc/pc-dnsfilter` and is not alive at boot. Only `Shaper` (system user's
  process) applies limits and takes snapshots, and only `DnsRuleWriter` (same process) writes `app-rules.json`;
  every user's engine reaches them through `ShapingProvider` (`ShapingClient`). Never call `NetCtl` or write the
  DNS file from the engine. The app list is per uid with system uids included; the system refuses `setUidPolicy` on non-app uids,
  so those entries get only the speed limit.
- Domain blocking is only a rules file for the ad blocker's DNS filter (`/data/misc/pc-dnsfilter/app-rules.json`,
  contract in the README). Only rules for every app (`uid` -1) exist: the filter is a hosts file and ignores per-app ones.
  Any other uid in that file is a full uid (1010xxx for user 10), never an app id. Do not touch the resolver or the ad blocker's component from here.
- Host names (Host names page): only `HostNameWriter` (system user's process) writes `/data/misc/pc-dnsfilter/host-names`
  (a hosts file; absent when empty). The ad blocker is the only one that binds over `/system/etc/hosts`: it folds that file
  into its own. Never bind or mount from here; a second bind on the same file would take the other off.
- UI text: pt-BR in `res/values-pt`, English in `res/values`; what happened and what to do, no em dash, no design
  explanations. A new string goes in both files.
- Not run on a device yet (no build was allowed): see README, "Not verified without a build". Test in the VM first.
- Commits: small, one topic, English, no AI attribution lines (no Co-Authored-By, no "Generated with").
- WireGuard (VPN page, `src/vpn/`): the kernel's WireGuard plus a VPN `NetworkAgent` (`TYPE_VPN_OEM`), never
  `VpnService` or wireguard-go. Only `TunnelController` (system user's process) touches `wg0` (through `NetCtl` and
  `pc-netctl.sh wgup|wgdown|wgstat`), registers the network or calls `setRequireVpnForUids`; screens go through
  `TunnelProvider`. wg-quick files are read and written only with WireGuard's classes (`wireguard-config`).
  Off by default: nothing runs until a tunnel exists and is switched on.
