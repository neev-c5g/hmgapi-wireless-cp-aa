#!/system/bin/sh
# USB Wi-Fi dongle driver for the HMG-API wireless projection mod (Gen5W tcc803x, Korea 260902).
#
# This service only puts the dongle in place of the head unit's own Wi-Fi: it loads 88x2bu.ko
# with the interface name wlan0, and keeps the projection AP on it: by default it runs hostapd and
# dnsmasq itself ("AP 직접 띄우기", direct_tick); with that setting off, the stock way (ap_tick).
#
# Steps, from boot (NEMESIS svcmgr, mode=restart):
#   1. AOA guard: the stock USB host service opens every new USB device's usbfs node and sends an
#      Android Accessory request; a Realtek dongle stops answering after that. Empty folders in the
#      free /dev/bus/usb/<bus>/<n> slots of the dongle's bus keep ueventd from making the dongle's
#      node (kernel drivers don't use usbfs). Other devices that land on a blocked slot get their
#      node back (folder removed, uevent "add").
#   2. Wait for Android (sys.boot_completed) and for the stock Wi-Fi to be quiet.
#   3. insmod 88x2bu.ko ifname=wlan0, only when no wlan0 exists and our module isn't loaded.
#      A marker with the boot id is written first: a boot that ended inside insmod skips the next one.
#   4. Keep: re-arm the guard, log wlan0 / wlan.driver.status / AP changes.
#
# Toolbox + mksh only (no printf, sed, awk, tail, head, cut, tr, wc, sort, find, busybox).
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
ID=__PKG_ID__
APP=${APP:-/data/nemesis/apps/$ID}
ST=${ST:-/data/local/tmp/$ID}
DRV=${DRV:-$APP/drv/88x2bu.ko}
MOD=88x2bu
IFN=wlan0
USB_SYS=${USB_SYS:-/sys/bus/usb/devices}
USBFS=${USBFS:-/dev/bus/usb}
NET=${NET:-/sys/class/net}
PROC=${PROC:-/proc}
GUARDF=${GUARDF:-/dev/.$ID.aoa}
# USB IDs in 88x2bu.ko (modinfo alias lines), vendor:product
IDS=" 0846:9055 0b05:1841 0b05:184c 0bda:b812 0bda:b82c 13b1:0043 13b1:0045 2001:331c 2001:331e 2001:331f 20f4:808a 2357:0115 2357:012d 2357:012e 2357:0138 7392:b822 7392:c822 "
umask 077

up() { _up=; { read _up _upx < $PROC/uptime; } 2>/dev/null; _up=${_up%%.*}; case "$_up" in ''|*[!0-9]*) _up=0 ;; esac; }
log() { up; echo "[${_up}s] $*"; }
rd() { _r=; { read -r _r < "$1"; } 2>/dev/null; }
bid() { rd $PROC/sys/kernel/random/boot_id; BID=${_r:-none}; }
n3() { case ${#1} in 1) echo 00$1 ;; 2) echo 0$1 ;; *) echo $1 ;; esac; }
has_mod() { grep -q "^$1 " $PROC/modules 2>/dev/null; }
is_id() { case "$IDS" in *" $1 "*) return 0 ;; esac; return 1; }

# DEV (sysfs dir), DID (vid:pid), DBUS, DNUM of the first supported dongle; 1 when none
find_dongle() {
  DEV=; DID=; DBUS=; DNUM=
  for _d in $USB_SYS/*; do
    case "${_d##*/}" in usb*|*:*) continue ;; esac
    rd $_d/idVendor; _v=$_r; rd $_d/idProduct; _p=$_r
    is_id "$_v:$_p" || continue
    rd $_d/busnum; _b=$_r; rd $_d/devnum; _n=$_r
    case "$_b$_n" in ''|*[!0-9]*) continue ;; esac
    DEV=$_d; DID=$_v:$_p; DBUS=$_b; DNUM=$_n
    return 0
  done
  return 1
}

# the bus's host controller path contains tcc-ehci: the modem's, never blocked
bus_modem() {
  _hp=$(cd -P "$USB_SYS/usb$1" 2>/dev/null && pwd -P)
  case "$_hp" in *tcc-ehci*) return 0 ;; esac
  return 1
}

# guard bus: the dongle's, else the one recorded on an earlier boot (same controller path)
guard_bus() {
  GBUS=
  if [ -n "$DBUS" ]; then
    GBUS=$DBUS
    _hp=$(cd -P "$USB_SYS/usb$DBUS" 2>/dev/null && pwd -P)
    [ -n "$_hp" ] && echo "$DBUS $_hp" > $ST/bus 2>/dev/null
  elif [ -f $ST/bus ]; then
    _rb=; _rp=; read _rb _rp < $ST/bus 2>/dev/null
    _hp=$(cd -P "$USB_SYS/usb$_rb" 2>/dev/null && pwd -P)
    [ -n "$_rp" ] && [ "$_hp" = "$_rp" ] && GBUS=$_rb
  fi
  case "$GBUS" in ''|*[!0-9]*) GBUS=; return 1 ;; esac
  [ "$GBUS" -ge 1 ] && [ "$GBUS" -le 127 ] || { GBUS=; return 1; }
  bus_modem $GBUS && { GBUS=; return 1; }
  return 0
}

# devnums on the guard bus of devices that aren't supported dongles (wired phone, hub, card reader):
# their slots are never blocked
taken() {
  TAKEN=" "
  for _d in $USB_SYS/*; do
    case "${_d##*/}" in usb*|*:*) continue ;; esac
    rd $_d/busnum; [ "$_r" = "$GBUS" ] || continue
    rd $_d/idVendor; _v=$_r; rd $_d/idProduct; _p=$_r
    is_id "$_v:$_p" && continue
    rd $_d/devnum; case "$_r" in ''|*[!0-9]*) ;; *) TAKEN="$TAKEN$_r " ;; esac
  done
}

# empty folders in the free slots 002..127 of the guard bus; recorded in $GUARDF (tmpfs, this boot)
guard_arm() {
  GMADE=0
  taken
  _gp=$USBFS/$(n3 $GBUS)
  [ -d $_gp ] && [ ! -L $_gp ] || return 0
  _g1=; [ -f $GUARDF ] && read _g1 < $GUARDF 2>/dev/null
  [ "$_g1" = "$BID" ] || { echo "$BID" > $GUARDF 2>/dev/null || return 0; }
  _i=2
  while [ $_i -le 127 ]; do
    _s=$_gp/$(n3 $_i)
    if [ ! -e $_s ] && [ ! -L $_s ] && case "$TAKEN" in *" $_i "*) false ;; *) true ;; esac; then
      mkdir $_s 2>/dev/null && { echo "$_s" >> $GUARDF; GMADE=$((GMADE + 1)); }
    fi
    _i=$((_i + 1))
  done
  return 0
}

# the dongle's node made before the guard: replaced by an empty folder
guard_swap() {
  [ -n "$DBUS" ] && [ "$DBUS" = "$GBUS" ] || return 0
  _s=$USBFS/$(n3 $DBUS)/$(n3 $DNUM)
  [ -d $_s ] && return 0
  if [ -e $_s ] && [ ! -L $_s ] && rm -f $_s 2>/dev/null && mkdir $_s 2>/dev/null; then
    echo "$_s" >> $GUARDF
    log "AOA guard: the dongle's node existed before the guard ($_s): replaced by an empty folder (the stock AOA request may already have reached it: unplug and replug the dongle if wlan0 doesn't come up)"
  fi
}

# a device on the guard bus that isn't a supported dongle or a hub, sitting on one of our folders:
# folder removed, uevent add (so a wired phone works)
guard_others() {
  [ -n "$GBUS" ] && [ -f $GUARDF ] || return 0
  for _d in $USB_SYS/*; do
    case "${_d##*/}" in usb*|*:*) continue ;; esac
    rd $_d/busnum; [ "$_r" = "$GBUS" ] || continue
    rd $_d/idVendor; _v=$_r; rd $_d/idProduct; _p=$_r
    is_id "$_v:$_p" && continue
    rd $_d/devnum; _n=$_r
    case "$_n" in ''|*[!0-9]*) continue ;; esac
    _s=$USBFS/$(n3 $GBUS)/$(n3 $_n)
    [ -d $_s ] && [ ! -L $_s ] || continue
    grep -q "^$_s\$" $GUARDF 2>/dev/null || continue
    rmdir $_s 2>/dev/null && echo add > $_d/uevent 2>/dev/null && log "AOA guard: gave $_v:$_p its node back ($_s)"
  done
}

guard() {
  [ -f $ST/noguard ] && return 0
  find_dongle
  guard_bus || return 0
  guard_arm
  [ $GMADE -gt 0 ] && log "AOA guard: bus $(n3 $GBUS), $GMADE free slots blocked"
  guard_swap
  guard_others
}

# stock Wi-Fi busy: its hostapd or wpa_supplicant running
# (a dead hostapd left as a zombie, state Z, doesn't count: on this car the stock one dies at boot,
# with no Wi-Fi chip, and stays a zombie)
live() { ps 2>/dev/null | grep -e "$1" | grep -v -q " Z "; }
stock_busy() { live hostapd || live wpa_supplicant; }

# The projection AP on the dongle's wlan0, through HMG-API's own tool (WifiAp: the stock
# setWifiApEnabledForConnectivity, the call the official mod's keeper makes). The keeper brings it
# up once each boot, from about 15 s, before the dongle's driver is in: the stock hostapd then dies
# on a wlan0 that isn't there, and nothing starts it again. So once wlan0 is ours and no hostapd is
# alive: stop (clears a stale "on") and start mode 2. The AP stays on whether a phone is connected
# or not: whenever it is gone (stock turned it off, hostapd died) it is started again, for as long
# as the dongle's wlan0 is there. AP_GAP s between tries for the first AP_FAST tries, then AP_SLOW s.
WIFIAP_JAR=${WIFIAP_JAR:-/system/framework/hmgapi-hook.jar}
AP_FAST=${AP_FAST:-6}
AP_GAP=${AP_GAP:-20}
AP_SLOW=${AP_SLOW:-60}
APN=0; APAT=0; APPK=0
# Parked (0.1.6, the owner's rule): the AP goes off only when, in this boot, the car's power has
# switched from on to off (the moment the stock goodbye animation plays) and after that, still in P,
# a door is opened. It comes back as soon as the power reads on again.
#   - A boot that starts with the car off (getting in, the door opened and closed before the car is on)
#     never counts: the AP stays on whether a phone is connected or not.
#   - HMG-API's own "parked" event (the wireless mod's bin/ap-event.sh, its marker file PARKF) is no
#     longer followed: its default rule (off, in P, a door opened and then closed) also matched right
#     after boot, and when "unparked" didn't come the AP stayed off for the whole drive.
# Readings come from hmgapid (HMG-API vehicle service, about 10 ms each). An empty reading changes
# nothing.
PARKF=${PARKF:-/data/local/tmp/wifi-ap-parked}
SEENON=0; OFFSEEN=0; PARKED=0; PWLAST=
reading() { hmgapid vehicle "$1" 2>/dev/null | while read -r _k _v; do [ "$_k" = "$1" ] && echo "$_v"; done; }
park_tick() {
  _pw=$(reading power)
  [ -n "$_pw" ] || return 0
  [ "$_pw" = "$PWLAST" ] || { log "car power: ${PWLAST:-?} -> $_pw"; PWLAST=$_pw; }
  if [ "$_pw" = on ]; then
    SEENON=1; OFFSEEN=0
    [ $PARKED = 0 ] || { PARKED=0; log "park: the car is on again: AP back"; }
    return 0
  fi
  [ $PARKED = 0 ] || return 0
  if [ $OFFSEEN = 0 ]; then
    [ $SEENON = 1 ] || return 0
    OFFSEEN=1; log "park: switched off (on -> $_pw): the AP stays on until a door is opened in P"
  fi
  [ "$(reading doors.closed)" = 0 ] && [ "$(reading gear.park)" = 1 ] || return 0
  PARKED=1; log "park: a door opened in P after the switch-off: AP off until the car is on"
}
parked() { [ $PARKED = 1 ]; }
wifiap() { CLASSPATH=$WIFIAP_JAR app_process /system/bin hmgapi.engine.WifiAp "$@" 2>&1; }
ap_tick() {
  # our module holds wlan0 (whatever load() concluded: a slow insmod can still end well)
  has_mod $MOD && [ -e $NET/$IFN ] || return 0
  if parked; then [ $APPK = 1 ] || { log "AP: car parked (switched off, door opened): AP stays off until the car is on"; APPK=1; }; return 0; fi
  [ $APPK = 0 ] || { log "AP: car on again: AP back"; APPK=0; APN=0; APAT=0; }
  if live hostapd; then [ $APN = 0 ] || { log "AP: up (hostapd alive)"; APN=0; APAT=0; }; return 0; fi
  up; [ $_up -ge $APAT ] || return 0
  [ -f $WIFIAP_JAR ] || { [ $APAT = 0 ] && log "AP: $WIFIAP_JAR not there (HMG-API not installed?)"; up; APAT=$((_up + 600)); return 0; }
  APN=$((APN + 1))
  # netd keeps the dead boot hostapd as its running SoftAP (a zombie it never reaped) and then refuses
  # a new start ("already running"): stopap reaps it. Then the stock stop/start through Android.
  _r0=$(ndc softap stopap 2>&1); _r1=$(wifiap stop); _r2=$(wifiap start 2)
  log "AP: try $APN: ndc stopap -> $_r0; stop -> $_r1; start 2 -> $_r2"
  up; if [ $APN -lt $AP_FAST ]; then APAT=$((_up + AP_GAP)); else APAT=$((_up + AP_SLOW)); fi
}

# "AP 직접 띄우기" (the wireless mod's setting direct_ap, on unless the owner turned it off): this
# service runs the AP itself on the dongle's wlan0, without Android's Wi-Fi service:
#   - the network is the stock CarPlay one, as the Wi-Fi service gives it to the stock apps
#     (bin/apcred.jar: getWifiApConfiguration ConnectivitySSID / ConnectivityPSK), so what the iPhone
#     and the Android phone are told over Bluetooth is this AP's; read again every CRED_GAP s, and
#     hostapd is restarted when it changed (the stock "new key");
#   - wlan0 gets the stock AP's address (192.168.0.1/24: HMG-API's firewall rules for the mod are for
#     that subnet), then the stock /system/bin/hostapd (nl80211) and the stock /system/bin/dnsmasq
#     (DHCP .10-.50) as children of this service;
#   - 5 GHz channel 149 (40 MHz) first; when hostapd ends within HFAST_S s twice, the next of
#     CHANS (non-DFS 5 GHz, then 2.4 GHz 6);
#   - a stock hostapd on wlan0 (HMG-API's boot keeper, a stock app) is stopped (ndc softap stopap);
#   - DPROP=1 while hostapd and dnsmasq both run: the mod then answers "AP on, mode 2" to the
#     Android Auto apps and skips its stock AP call (the mod's DirectAp);
#   - parked (switched off in this boot, then a door opened in P), the setting turned off, wlan0 gone: both stop, DPROP=0.
# The SSID and password are never logged.
DSET=${DSET:-/data/hmgapi/settings/wireless-carplay-aa.json}
DPROP=sys.wifidongle.ap
AP_IP=192.168.0.1
DW=${DW:-$ST/ap}
HCONF=${HCONF:-/data/misc/wifi/hostapd-dongle.conf}
APCRED=${APCRED:-$APP/bin/apcred.jar}
CHANS=${CHANS:-149 157 36 44 6}
CRED_GAP=${CRED_GAP:-120}
HFAST_S=${HFAST_S:-10}
# The AP's name: this head unit's own, "Hyundai_" and 6 letters/digits made from its serial number
# (bin/apcred.jar ApName), the same every boot and different from other cars. Published in NPROP: the
# wireless mod gives this name, with the stock CarPlay password, to the iPhone (iAP2) and the Android
# Auto apps while the direct AP runs. The stock CarPlay Wi-Fi settings themselves stay as they are.
NPROP=sys.wifidongle.ssid
APNAME=
apname() {
  [ -n "$APNAME" ] && return 0
  _an=$(CLASSPATH=$APCRED app_process /system/bin ApName 2>&1)
  case "$_an" in Hyundai_[0-9A-Z][0-9A-Z][0-9A-Z][0-9A-Z][0-9A-Z][0-9A-Z]) APNAME=$_an; setprop $NPROP $APNAME 2>/dev/null; log "AP direct: AP name $APNAME (from the head unit's serial number)" ;;
    *) dlog "AP name not made (${_an:-no answer}): the stock CarPlay name is used" ;; esac
}
DHCPBY=; HPID=; DPID=; CHI=1; HSTART=0; HFAILS=0; HAT=0; CREDAT=0; SSID=; PSK=; DLAST=; DMODE=
direct_on() { ! grep -q '"direct_ap" *: *false' $DSET 2>/dev/null; }
# a child of ours, by pid, still running as $2 (not a zombie)
alive() { [ -n "$1" ] || return 1; _sn=; _ss=; { read _sp _sn _ss _sr < $PROC/$1/stat; } 2>/dev/null; [ "$_sn" = "($2)" ] && [ -n "$_ss" ] && [ "$_ss" != Z ]; }
dlog() { [ "$DLAST" = "$1" ] && return 0; DLAST=$1; log "AP direct: $1"; }
cred() {
  mkdir -p $DW; rm -f $DW/cred
  _co=$(CLASSPATH=$APCRED app_process /system/bin ApCred $DW/cred 2>&1)
  _s=; _p=; { read -r _s; read -r _p; } < $DW/cred 2>/dev/null
  rm -f $DW/cred
  case "$_co" in OK*) ;; *) _s= ;; esac
  [ -n "$_s" ] && [ ${#_p} -ge 8 ] || { dlog "can't read the CarPlay Wi-Fi network: ${_co:-no answer}"; return 1; }
  if [ "$_s" != "$SSID" ] || [ "$_p" != "$PSK" ]; then
    [ -n "$SSID" ] && log "AP direct: the CarPlay network changed (${_co#OK }): AP restarted with it"
    [ -z "$SSID" ] && log "AP direct: CarPlay network read (${_co#OK })"
    SSID=$_s; PSK=$_p; CHANGED=1
  fi
  return 0
}
hconf() {
  if [ $1 -le 14 ]; then _hm=g; _ht='[SHORT-GI-20]'; else _hm=a; _ht='[HT40+][SHORT-GI-20][SHORT-GI-40]'; fi
  { print -r -- "interface=$IFN"; print -r -- "driver=nl80211"; print -r -- "ctrl_interface=/data/misc/wifi/hostapd"
    print -r -- "ssid=${APNAME:-$SSID}"; print -r -- "channel=$1"; print -r -- "hw_mode=$_hm"; print -r -- "ieee80211n=1"
    print -r -- "ht_capab=$_ht"; print -r -- "max_num_sta=5"; print -r -- "ignore_broadcast_ssid=0"; print -r -- "wpa=2"
    print -r -- "wpa_key_mgmt=WPA-PSK"; print -r -- "rsn_pairwise=CCMP"; print -r -- "wpa_passphrase=$PSK"; } > $HCONF.tmp 2>/dev/null || return 1
  # hostapd drops to the wifi user (1010) at start, like the stock one
  chown 1000:1010 $HCONF.tmp 2>/dev/null; chmod 660 $HCONF.tmp; mv $HCONF.tmp $HCONF
}
chan() { set -- $CHANS; [ $CHI -le $# ] || CHI=1; eval "CH=\${$CHI}"; }
ip_on() { ifconfig $IFN 2>/dev/null | grep -q "ip $AP_IP "; }
ip_set() {
  ip_on && return 0
  ifconfig $IFN $AP_IP netmask 255.255.255.0 up 2>/dev/null
  ip_on || ndc interface setcfg $IFN $AP_IP 24 up >/dev/null 2>&1
  ip_on
}
setp() { [ "$(getprop $DPROP 2>/dev/null)" = "$1" ] || setprop $DPROP $1 2>/dev/null; }
dstop() {
  [ -n "$HPID$DPID" ] && log "AP direct: stopped ($1)"
  setp 0
  [ -n "$HPID" ] && kill $HPID 2>/dev/null
  [ -n "$DPID" ] && kill $DPID 2>/dev/null
  rd $DW/dnsin; [ -n "$_r" ] && kill $_r 2>/dev/null
  rm -f $DW/hostapd.pid $DW/dnsmasq.pid $DW/dnsin
  HPID=; DPID=; HAT=0
}
hstart() {
  hconf $CH || { dlog "can't write $HCONF"; return 1; }
  hostapd -e /data/misc/wifi/entropy.bin $HCONF > /dev/null 2>&1 &
  HPID=$!; echo $HPID > $DW/hostapd.pid; up; HSTART=$_up
  log "AP direct: hostapd started on $IFN, channel $CH (pid $HPID)"
}
dstart() {
  # Android's dnsmasq reads netd's commands from its stdin and ends at end of file: a pipe from a
  # long sleep keeps that open (the sleep's pid is kept to stop it with dnsmasq)
  # its pid: the one dnsmasq writes (--pid-file), not $! (a pipeline's)
  rm -f $DW/dnsmasq.run
  { sleep 2147483 & echo $! > $DW/dnsin; wait; } | dnsmasq --keep-in-foreground --no-resolv --no-poll --dhcp-authoritative \
    --pid-file=$DW/dnsmasq.run --interface=$IFN --bind-interfaces --dhcp-range=192.168.0.10,192.168.0.50,255.255.255.0,1h \
    --dhcp-option=3 --dhcp-option=6 > /dev/null 2>&1 &
  DPID=; _w=0
  while [ $_w -lt 5 ]; do rd $DW/dnsmasq.run; alive "$_r" dnsmasq && { DPID=$_r; break; }; sleep 1; _w=$((_w + 1)); done
  if [ -n "$DPID" ]; then echo $DPID > $DW/dnsmasq.pid; log "AP direct: dnsmasq started (pid $DPID)"
  else log "AP direct: dnsmasq didn't start (no pid after 5 s)"; rd $DW/dnsin; [ -n "$_r" ] && kill $_r 2>/dev/null; fi
}
# other hostapd processes than ours: the stock one (netd)
stock_hostapd() { _n=$(ps 2>/dev/null | grep hostapd | grep -v " Z " | grep -c hostapd); _o=0; alive "$HPID" hostapd && _o=1; [ "${_n:-0}" -gt $_o ]; }
direct_tick() {
  mkdir -p $DW
  has_mod $MOD && [ -e $NET/$IFN ] || { dstop "no $IFN"; return 0; }
  if parked; then dstop "car parked: off until the car is on"; return 0; fi
  up
  CHANGED=0
  apname
  if [ -z "$SSID" ] || [ $_up -ge $CREDAT ]; then CREDAT=$((_up + CRED_GAP)); cred || { CREDAT=$((_up + 15)); [ -n "$HPID" ] || return 0; }; fi
  [ $CHANGED = 1 ] && [ -n "$HPID" ] && { kill $HPID 2>/dev/null; HPID=; setp 0; HAT=0; }
  if stock_hostapd; then _r0=$(ndc softap stopap 2>&1); log "AP direct: stock hostapd on $IFN stopped (ndc softap stopap -> $_r0)"; fi
  ip_set || dlog "can't set $AP_IP on $IFN"
  if ! alive "$HPID" hostapd; then
    if [ -n "$HPID" ]; then
      setp 0; up; _ran=$((_up - HSTART))
      if [ $_ran -lt $HFAST_S ]; then HFAILS=$((HFAILS + 1)); else HFAILS=0; fi
      log "AP direct: hostapd ended after ${_ran}s on channel $CH"
      HPID=; rm -f $DW/hostapd.pid
      if [ $HFAILS -ge 2 ]; then CHI=$((CHI + 1)); HFAILS=0; chan; log "AP direct: next channel $CH"; fi
      HAT=$((_up + 3))
    fi
    up; [ $_up -ge $HAT ] || return 0
    chan; hstart; return 0
  fi
  # DHCP: ours, or the stock one netd runs on wlan0 (started with the stock AP by HMG-API's boot
  # keeper; it holds the DHCP port, so ours can't start next to it, and it serves the same subnet)
  if ! alive "$DPID" dnsmasq && live dnsmasq; then
    [ "$DHCPBY" = stock ] || { log "AP direct: the stock dnsmasq (netd) serves DHCP"; DHCPBY=stock; }
  elif ! alive "$DPID" dnsmasq; then
    DHCPBY=ours
    [ -n "$DPID" ] && log "AP direct: dnsmasq ended"
    rd $DW/dnsin; [ -n "$_r" ] && kill $_r 2>/dev/null
    dstart; return 0
  fi
  up; [ $((_up - HSTART)) -ge 30 ] && HFAILS=0
  [ "$(getprop $DPROP 2>/dev/null)" = 1 ] || log "AP direct: up (channel $CH, $AP_IP, DHCP)"
  setp 1
}
# a restarted service: the last instance's hostapd / dnsmasq (pid files, checked by name) go
dclean() {
  rd $DW/hostapd.pid; alive "$_r" hostapd && { kill $_r 2>/dev/null; log "AP direct: last run's hostapd stopped"; }
  rd $DW/dnsmasq.pid; alive "$_r" dnsmasq && { kill $_r 2>/dev/null; log "AP direct: last run's dnsmasq stopped"; }
  rd $DW/dnsin; alive "$_r" sleep && kill $_r 2>/dev/null
  rm -f $DW/hostapd.pid $DW/dnsmasq.pid $DW/dnsin
  setp 0
}
# the AP, as the owner set it: direct (this service) or the stock way (ap_tick)
ap_keep() {
  park_tick
  if direct_on; then
    [ "$DMODE" = direct ] || { log "AP: direct mode (setting direct_ap on)"; DMODE=direct; }
    direct_tick
  else
    [ "$DMODE" = stock ] || { log "AP: stock mode (setting direct_ap off)"; DMODE=stock; dstop "setting off"; }
    ap_tick
  fi
}

load() {
  if [ ! -s $DRV ]; then log "driver: $DRV missing"; return 1; fi
  if [ -e $NET/$IFN ]; then log "driver: $IFN already exists (another driver has it), dongle not loaded this boot"; return 1; fi
  echo "$BID" > $ST/try.tmp 2>/dev/null && mv $ST/try.tmp $ST/try 2>/dev/null
  _t=; [ -f $ST/try ] && read _t < $ST/try 2>/dev/null
  [ "$_t" = "$BID" ] || { log "driver: can't write $ST/try, not loading"; return 1; }
  rm -f $ST/rc
  log "driver: insmod $MOD ifname=$IFN (dongle $DID, bus $DBUS)"
  ( insmod $DRV ifname=$IFN if2name=wlx%d > $ST/insmod.out 2>&1; echo $? > $ST/rc.tmp && mv $ST/rc.tmp $ST/rc ) &
  _w=0
  while [ ! -f $ST/rc ] && [ $_w -lt 15 ]; do sleep 1; _w=$((_w + 1)); done
  _rc=; [ -f $ST/rc ] && read _rc < $ST/rc 2>/dev/null
  _o=; [ -s $ST/insmod.out ] && read -r _o < $ST/insmod.out 2>/dev/null
  if [ -z "$_rc" ]; then log "driver: insmod still running after 15 s"; return 1; fi
  if [ "$_rc" != 0 ] || ! has_mod $MOD; then log "driver: insmod failed (rc=$_rc ${_o})"; rm -f $ST/try; return 1; fi
  _w=0
  while [ ! -e $NET/$IFN ] && [ $_w -lt 10 ]; do sleep 1; _w=$((_w + 1)); done
  rm -f $ST/try
  if [ -e $NET/$IFN ]; then
    _dl=$(cd -P $NET/$IFN/device/driver 2>/dev/null && pwd -P)
    log "driver: loaded, $IFN is up as ${_dl##*/}"
    return 0
  fi
  log "driver: module loaded but no $IFN yet (is the dongle plugged in?)"
  return 0
}

# HAL view of the driver; set to ok while our module holds wlan0 (not verified on this car: logged)
drvstat() {
  _ds=$(getprop wlan.driver.status 2>/dev/null)
  if has_mod $MOD && [ -e $NET/$IFN ] && [ "$_ds" != ok ] && [ ! -f $ST/noprop ]; then
    setprop wlan.driver.status ok 2>/dev/null
    log "wlan.driver.status: '$_ds' -> ok ($MOD holds $IFN)"
    _ds=ok
  fi
}

snap() {
  _sw=n; [ -e $NET/$IFN ] && _sw=y
  _sm=n; has_mod $MOD && _sm=y
  _sb=n; has_mod bcmdhd && _sb=y
  _sh=n; live hostapd && _sh=y
  _snap="$MOD=$_sm bcmdhd=$_sb $IFN=$_sw hostapd=$_sh driver.status=$(getprop wlan.driver.status 2>/dev/null) dongle=${DID:-none}"
}

diag() {
  [ -f $ST/diag.$BID ] && return 0
  : > $ST/diag.$BID
  _f=$ST/wifi-diag.txt
  { echo "== $(date) boot $BID"; snap; echo "$_snap"
    echo "== logcat (Wi-Fi HAL, state machine, softap)"
    logcat -d -v time -s WifiHW:* WifiStateMachine:* WifiService:* SoftapController:* NetworkManagementService:* WifiMonitor:* hostapd:* netd:* TetherController:* 2>/dev/null
    echo "== HMG-API Wi-Fi keeper"; ls -l /data/hmgapi/wifi /data/hmgapi/logs/hmgapi 2>&1
    for f in /data/hmgapi/wifi/* /data/hmgapi/logs/hmgapi/wifi*.log; do [ -f $f ] && { echo "-- $f"; cat $f; }; done
    echo "== dmesg"; dmesg 2>/dev/null
  } > $_f.tmp 2>&1 && mv $_f.tmp $_f
  log "diagnostics saved: $_f"
}

# wlan0 gone while our driver holds it (0.1.6): the USB dongle dropped off the bus. What the kernel,
# the stock Wi-Fi and the car's power said around it goes to the service's log folder (readable over
# ADB as shell), at most 3 a boot, the last 10 kept (drop-0 .. drop-9).
LOGD=${LOGD:-/data/nemesis/logs/$ID}
DROPN=0; WPREV=
dropdiag() {
  DROPN=$((DROPN + 1)); [ $DROPN -le 3 ] || return 0
  _q=0; [ -f $ST/dropseq ] && read _q < $ST/dropseq 2>/dev/null
  case "$_q" in [0-9]) ;; *) _q=0 ;; esac
  _f=$LOGD/drop-$_q.txt
  _q=$((_q + 1)); [ $_q -le 9 ] || _q=0; echo $_q > $ST/dropseq
  mkdir -p $LOGD
  up
  { echo "== $(date) boot $BID uptime ${_up}s: $IFN gone ($1)"; snap; echo "$_snap"
    echo "== car: power $(reading power), gear.park $(reading gear.park), doors.closed $(reading doors.closed)"
    echo "== USB devices"
    for d in $USB_SYS/*; do [ -f $d/idVendor ] || continue; rd $d/idVendor; _v=$_r; rd $d/idProduct; echo "${d##*/} $_v:$_r"; done
    echo "== logcat (last 3000 lines)"; logcat -v time -t 3000 2>/dev/null
    echo "== dmesg"; dmesg 2>/dev/null
  } > $_f.tmp 2>&1 && mv $_f.tmp $_f && chmod 644 $_f
  log "dongle drop diagnostics saved: $_f"
}

main() {
  mkdir -p $ST
  bid
  log "start (boot $BID)"
  dclean
  case "$(getprop ro.board.platform 2>/dev/null)" in
    tcc803x) ;;
    *) log "not a tcc803x head unit: this driver is built for tcc803x, idle"; while :; do sleep 3600; done ;;
  esac
  _t=; [ -f $ST/try ] && read _t < $ST/try 2>/dev/null
  SKIP=0
  if [ -n "$_t" ] && [ "$_t" != "$BID" ]; then
    log "driver: the last boot ended while the driver was being loaded: not loading this boot (next boot tries again)"
    rm -f $ST/try; SKIP=1
  fi
  # 1. guard first, every second until Android is up
  until [ "$(getprop sys.boot_completed 2>/dev/null)" = 1 ]; do guard; sleep 1; done
  log "Android is up"
  LOADED=0; [ $SKIP = 1 ] && LOADED=2
  has_mod $MOD && LOADED=1 && log "driver: $MOD already loaded (service restarted)"
  QUIET=0; WAITED=0; LAST=; WLAST=; up; DIAGAT=$((_up + 180))
  while :; do
    guard
    # insmod returned (even after the 15 s wait): not a hang, the marker goes
    [ -f $ST/try ] && [ -f $ST/rc ] && rm -f $ST/try
    if [ $LOADED = 0 ]; then
      if [ -z "$DEV" ]; then
        [ "$WLAST" = nodongle ] || { log "waiting for a supported USB Wi-Fi dongle"; WLAST=nodongle; }
      elif stock_busy && [ $WAITED -lt 60 ]; then
        QUIET=0; WAITED=$((WAITED + 1))
        [ "$WLAST" = busy ] || { log "stock Wi-Fi busy (hostapd/wpa_supplicant): waiting"; WLAST=busy; }
      else
        QUIET=$((QUIET + 1)); WAITED=$((WAITED + 1))
        if [ $QUIET -ge 5 ] || [ $WAITED -ge 60 ]; then
          if load; then LOADED=1; else LOADED=2; fi
          up; DIAGAT=$((_up + 90))
        fi
      fi
    fi
    drvstat
    # our driver loaded and wlan0 was there on the last round, gone now: the dongle dropped
    _wn=n; [ -e $NET/$IFN ] && _wn=y
    [ "$WPREV" = y ] && [ $_wn = n ] && has_mod $MOD && dropdiag "dongle ${DID:-none}"
    WPREV=$_wn
    ap_keep
    snap
    [ "$_snap" = "$LAST" ] || { log "$_snap"; LAST=$_snap; }
    up; [ $DIAGAT -gt 0 ] && [ $_up -ge $DIAGAT ] && { diag; DIAGAT=0; }
    if [ $LOADED = 0 ]; then sleep 1; else sleep 3; fi
  done
}

[ "$DONGLE_LIB" = 1 ] || main
