#!/system/bin/sh
# SPDX-License-Identifier: AGPL-3.0-or-later
# Own one verified 5 GHz Realtek USB interface on the Korean NEEV head unit.
export PATH=/system/bin:/system/xbin:/data/nemesis/bin
export LD_LIBRARY_PATH=/vendor/lib:/system/lib
umask 077

BASE=/data/nemesis/neev-usb-wifi
VENDOR=$BASE/vendor/hkg-2.0.2
MOD_DIR=/data/hmgapi/mods/neev-usb-wifi
APP_DIR=$MOD_DIR/ap
PROVIDER_JAR=$MOD_DIR/provider.jar
TMP_DIR=/data/local/tmp/neev_usb_wifi
WORK=/data/misc/wifi/neev_usb_wifi
STATIONS=/data/local/tmp/neev_usb_wifi_sta.list
CONF=$BASE/config/hotspot.conf
GW=192.168.43.1
NET=192.168.43.0/24
CHAIN=NEEVCP_USB_AP
CHAIN_IN=NEEVCP_USB_IN
CHAIN_OUT=NEEVCP_USB_OUT
ACTIVE_IFACE=
ACTIVE_TOKEN=
ACTIVE_IFINDEX=
ADDED_ROUTES=
ADDED_ADDRESS=0
LINK_STARTED=0
# This goes to hmgapid's service log even if the private AP directory is unavailable.
AP_SERVICE_VERSION=1.0.9
echo "AP_STARTUP version=$AP_SERVICE_VERSION phase=ENTRY"
echo 'AP_PACKAGE name=neev-usb-wifi version=0.1.7'
startup_fail() { echo "AP_STARTUP_FAILURE reason=$1"; exit 3; }
[ -f "$APP_DIR/runtime.sh" ] && [ ! -L "$APP_DIR/runtime.sh" ] || startup_fail RUNTIME_MISSING
. "$APP_DIR/runtime.sh" || startup_fail RUNTIME_SOURCE

prepare_paths() {
    local item
    for item in "$BASE" "$VENDOR" "$VENDOR/bin" "$VENDOR/modules" "$BASE/config" "$CONF" "$TMP_DIR" "$WORK" "$WORK/ctrl" "$TMP_DIR/leases" "$STATIONS"; do
        [ ! -L "$item" ] || return 1
    done
    mkdir -p "$TMP_DIR" "$TMP_DIR/leases" "$WORK" "$WORK/ctrl" || return 1
    chown 0:0 "$TMP_DIR" && chmod 751 "$TMP_DIR" || return 1
    # Inspect files this service writes, not unrelated leftovers in the directory.
    # A previous debug kit may legitimately have left a link of its own here.
    for item in daemon_stdout.log service-state.txt service-detail.txt service-detail.new daemon.pid insmod.log hostapd_usb hostapd_usb.new hostapd.log dnsmasq.log hostapd.pid dnsmasq.pid hostapd.exit dnsmasq.exit door-power-state door-power-state.new door-power-event door-power-event.new; do
        [ ! -L "$TMP_DIR/$item" ] || return 1
        [ ! -e "$TMP_DIR/$item" ] || [ -f "$TMP_DIR/$item" ] || return 1
    done
    for item in "$WORK/entropy.bin" "$WORK/hostapd.conf" "$TMP_DIR/leases/dnsmasq.leases"; do
        [ ! -L "$item" ] || return 1
        [ ! -e "$item" ] || [ -f "$item" ] || return 1
    done
    for item in "$WORK" "$WORK/ctrl" "$TMP_DIR/leases"; do
        chown 1010:1010 "$item" && chmod 700 "$item" || return 1
    done
    touch "$STATIONS" && chown 1010:1010 "$STATIONS" && chmod 600 "$STATIONS"
}

matches_file() {
    local digest
    [ -f "$1" ] && [ ! -L "$1" ] || return 1
    digest=$(md5 "$1") && [ "${digest%% *}" = "$2" ]
}
check_assets() {
    matches_file "$VENDOR/bin/usbwifistatus.jar" f21b1f06c8b3655b6bea4ed7d19d9b59 &&
        matches_file "$VENDOR/modules/88x2bu.ko" dc2f643ceb8d5739d70960a54507fe8f &&
        matches_file "$VENDOR/modules/8851bu.ko" f127be464175f901a374554236c147d7
}

read_credentials() {
    local k v
    ssid=
    secret=
    [ -f "$CONF" ] && [ ! -L "$CONF" ] || return 1
    # Read installer-generated records as data, including any embedded '=' in the passphrase.
    while IFS= read -r v; do
        k=${v%%=*}; v=${v#*=}
        case "$k" in
            AP_SSID) [ -z "$ssid" ] || return 1; ssid=$v;;
            AP_PASS) [ -z "$secret" ] || return 1; secret=$v;;
        esac
    done < "$CONF"
    case "$ssid" in Hyundai_[0-9][0-9][0-9][0-9][0-9][0-9]) ;; *) return 1;; esac
    [ "${#secret}" -ge 8 ] && [ "${#secret}" -le 63 ]
}

usb_family() {
    local wanted=$1 ident family extra
    [ -f "$APP_DIR/driver-ids" ] && [ ! -L "$APP_DIR/driver-ids" ] || return 1
    while read -r ident family extra; do
        [ "$ident" = "$wanted" ] && [ -z "$extra" ] || continue
        case "$family" in 88x2bu|8851bu) echo "$family"; return 0;; esac
    done < "$APP_DIR/driver-ids"
    return 1
}

adapter_family() {
    local d v p match seen= count=0
    for d in /sys/bus/usb/devices/*; do
        [ -r "$d/idVendor" ] && [ -r "$d/idProduct" ] || continue
        v=; p=
        IFS= read -r v < "$d/idVendor" || [ -n "$v" ] || continue
        IFS= read -r p < "$d/idProduct" || [ -n "$p" ] || continue
        case "$v:$p" in
            0bda:1a2b) match=storage;;
            *) match=$(usb_family "$v:$p") || continue;;
        esac
        count=$((count+1))
        if [ "$count" -gt 1 ]; then echo ambiguous; return; fi
        if [ "$v:$p" = 2357:012e ] && [ "$match" = 88x2bu ]; then
            seen=$match
        fi
    done
    echo "$seen"
}

driver_loaded() {
    local wanted=$1 name rest
    [ -r /proc/modules ] || return 1
    while read -r name rest; do
        [ "$name" != "$wanted" ] || return 0
    done < /proc/modules
    return 1
}

# An unrelated native wlan0 is allowed to coexist with the Realtek primary.
# Only the Java verifier can establish which interface belongs to the dongle.
select_usb_primary() {
    if ap_select; then return 0; fi
    # Interpret the verifier's snapshot first. The device may be unplugged or
    # finish binding before the next shell check.
    if [ "$SELECT_REASON" = PRIMARY_PROC_MISSING ] &&
            [ ! -d /proc/net/rtl88x2bu/rtwlan0 ] && [ ! -d /proc/net/rtl88x2bu/wlan0 ]; then
        if [ -e /sys/class/net/rtwlan0 ] || [ -e /sys/class/net/wlan0 ]; then
            ap_phase WLAN0_UNVERIFIED REALTEK_PRIMARY_MISSING
        else
            ap_phase WAIT_INTERFACE
        fi
    else
        ap_phase WLAN0_UNVERIFIED "$SELECT_REASON"
    fi
    return 1
}

# Sharing the driver does not make a network configuration ours. Check the
# selected netdev and its Realtek siblings without touching a native wlan0.
interface_admin_down() {
    local flags
    [ -r "/sys/class/net/$1/flags" ] && read -r flags < "/sys/class/net/$1/flags" || return 1
    case "$flags" in 0x*) flags=${flags#0x};; *) return 1;; esac
    case "$flags" in ''|*[!0-9A-Fa-f]*) return 1;; esac
    [ "${#flags}" -le 8 ] && [ "$((0x$flags & 1))" = 0 ]
}

interface_idle() {
    local iface=$1 addresses routes family
    interface_admin_down "$iface" && [ ! -L "/sys/class/net/$iface/master" ] || return 1
    for family in -4 -6; do
        addresses=$(ip -o "$family" addr show dev "$iface") || return 1
        routes=$(ip "$family" route show table all dev "$iface") || return 1
        [ -z "$addresses$routes" ] || return 1
    done
}

radio_available() {
    local entry iface
    interface_idle "$ACTIVE_IFACE" || { ap_phase USB_INTERFACE_IN_USE PRIMARY_BUSY_OR_UNREADABLE; return 1; }
    for entry in /sys/class/net/rtwlan* /proc/net/rtl88x2bu/wlan*; do
        [ -d "$entry" ] || continue
        iface=${entry##*/}
        case "$iface" in rtwlan[0-9]*|wlan[0-9]*) ;; *) continue;; esac
        [ "$iface" = "$ACTIVE_IFACE" ] && continue
        interface_idle "$iface" || { ap_phase USB_INTERFACE_IN_USE SIBLING_BUSY_OR_UNREADABLE; return 1; }
    done
    ap_active_identity || { ap_phase WLAN0_UNVERIFIED IDENTITY_CHANGED; return 1; }
}

load_driver() {
    local family=$1
    [ "$family" = 88x2bu ] || return 1
    AP_DRIVER_FAILURE_PHASE=DRIVER_FAILED
    driver_loaded "$family" && return 0
    if [ -e /sys/class/net/rtwlan0 ] || [ -L /sys/class/net/rtwlan0 ]; then
        AP_DRIVER_FAILURE_PHASE=USB_INTERFACE_IN_USE
        return 1
    fi
    echo "AP_DRIVER state=loading family=$family"
    insmod "$VENDOR/modules/88x2bu.ko" ifname=rtwlan%d if2name=rtwlan%d rtw_power_mgnt=0 rtw_ips_mode=0 rtw_enusbss=0 rtw_en_napi=0 rtw_en_gro=0 >> "$TMP_DIR/insmod.log" 2>&1
    if ! driver_loaded "$family"; then
        insmod "$VENDOR/modules/88x2bu.ko" ifname=rtwlan%d if2name=rtwlan%d >> "$TMP_DIR/insmod.log" 2>&1
    fi
    if driver_loaded "$family"; then
        echo "AP_DRIVER state=ready family=$family"
        return 0
    fi
    echo "AP_DRIVER state=failed family=$family"
    return 1
}

preload_drivers() {
    # Bind a dongle present during boot and one inserted later using the same
    # path. Loading these pinned drivers does not configure any network interface.
    ap_phase DRIVER_PRELOAD
    load_driver 88x2bu || :
}

prepare_hostapd() {
    # Rebuild from this target's own binary on each service start. A prior daemon
    # may have left an executable in /data/local/tmp.
    [ "${HOSTAPD_READY:-0}" = 0 ] || return 0
    local temp="$TMP_DIR/hostapd_usb.new"
    rm -f "$temp" || return 1
    ap_java "$VENDOR/bin/usbwifistatus.jar" com.hkg.usbwifi.UsbWifiStatusMain patch-hostapd /system/bin/hostapd "$temp" &&
        [ -s "$temp" ] && chmod 755 "$temp" && mv "$temp" "$TMP_DIR/hostapd_usb" || return 1
    HOSTAPD_READY=1
}

write_radio_config() {
    [ -s "$WORK/entropy.bin" ] || dd if=/dev/urandom of="$WORK/entropy.bin" bs=256 count=1 2>/dev/null || return 1
    cat > "$WORK/hostapd.conf" <<EOF
driver=nl80211
interface=$ACTIVE_IFACE
ctrl_interface=$WORK/ctrl
hw_mode=a
channel=36
ieee80211n=1
ssid=$ssid
wpa=2
rsn_pairwise=CCMP
wpa_passphrase=$secret
EOF
    [ "$?" = 0 ] || return 1
    local file
    for file in "$WORK/entropy.bin" "$WORK/hostapd.conf"; do
        chown 1010:1010 "$file" && chmod 600 "$file" || return 1
    done
}

ensure_address() {
    local addresses
    addresses=$(ip -4 addr show dev "$ACTIVE_IFACE") || return 1
    case "$addresses" in
        *"inet $GW/24 "*) return 0;;
        *"inet "*) return 1;;
        *) ip addr add "$GW/24" broadcast 192.168.43.255 dev "$ACTIVE_IFACE" || return 1
           ADDED_ADDRESS=1;;
    esac
}

open_network() {
    local table route
    ensure_address || return 1
    for table in main 60 61; do
        route=$(ip route show table "$table" | grep -F "$NET " )
        case "$route" in
            *" dev $ACTIVE_IFACE "*|*" dev $ACTIVE_IFACE") ;;
            '') ip route add "$NET" dev "$ACTIVE_IFACE" src "$GW" table "$table" || return 1
                ADDED_ROUTES="$ADDED_ROUTES $table";;
            *) return 1;;
        esac
    done
    for chain in "$CHAIN_IN" "$CHAIN_OUT"; do
        iptables -nL "$chain" >/dev/null 2>&1 || iptables -N "$chain" || return 1
        iptables -F "$chain" || return 1
    done
    # These chains are owned by this AP. Restrict traffic on the verified USB interface:
    # peers must be on its 192.168.43/24 subnet, except the DHCP request which
    # necessarily comes from 0.0.0.0 before the phone has an address.
    iptables -A "$CHAIN_IN" -s 0.0.0.0/32 -p udp --sport 68 --dport 1067 -j ACCEPT || return 1
    iptables -A "$CHAIN_IN" -s "$NET" -p udp --sport 68 --dport 1067 -j ACCEPT || return 1
    iptables -A "$CHAIN_OUT" -p udp --sport 1067 --dport 68 -j ACCEPT || return 1
    iptables -A "$CHAIN_IN" -s "$NET" -m state --state ESTABLISHED,RELATED -j ACCEPT || return 1
    iptables -A "$CHAIN_OUT" -d "$NET" -m state --state ESTABLISHED,RELATED -j ACCEPT || return 1
    # CarPlay, plus Android Auto's explicitly documented listener. Permit
    # both source and destination port forms for sessions started either way.
    local protocol port direction
    for protocol in tcp udp; do
        for port in 5000:5001 5020 5353 6000:6003 6011 6020 6030 7000; do
            for direction in --sport --dport; do
                iptables -A "$CHAIN_IN" -s "$NET" -p "$protocol" "$direction" "$port" -j ACCEPT || return 1
                iptables -A "$CHAIN_OUT" -d "$NET" -p "$protocol" "$direction" "$port" -j ACCEPT || return 1
            done
        done
    done
    # mDNS replies also leave the AP towards the IPv4 multicast group.
    iptables -A "$CHAIN_OUT" -d 224.0.0.251 -p udp --dport 5353 -j ACCEPT || return 1
    iptables -A "$CHAIN_IN" -s "$NET" -d "$GW" -p tcp --dport 40515 -j ACCEPT || return 1
    # adbd remains off unless the owner starts NEMESIS wireless ADB.
    iptables -A "$CHAIN_IN" -s "$NET" -d "$GW" -p tcp --dport 5555 -j ACCEPT || return 1
    iptables -D INPUT -i "$ACTIVE_IFACE" -j "$CHAIN" >/dev/null 2>&1
    iptables -D OUTPUT -o "$ACTIVE_IFACE" -j "$CHAIN" >/dev/null 2>&1
    iptables -D INPUT -i "$ACTIVE_IFACE" -j "$CHAIN_IN" >/dev/null 2>&1
    iptables -D OUTPUT -o "$ACTIVE_IFACE" -j "$CHAIN_OUT" >/dev/null 2>&1
    iptables -I INPUT 1 -i "$ACTIVE_IFACE" -j "$CHAIN_IN" || return 1
    if ! iptables -I OUTPUT 1 -o "$ACTIVE_IFACE" -j "$CHAIN_OUT"; then
        iptables -D INPUT -i "$ACTIVE_IFACE" -j "$CHAIN_IN" >/dev/null 2>&1
        return 1
    fi
}

stop_radio() {
    local table stop_reason=
    case "${AP_PHASE:-}" in SERVICES_RUNNING|DHCP_RECOVERING) stop_reason=${1:-};; esac
    if ! ap_stop_children; then
        ap_record_radio_stop "$stop_reason" || :
        ap_phase STOP_TIMEOUT
        return 1
    fi
    if [ -n "$ACTIVE_IFACE" ] && [ "$LINK_STARTED" = 1 ]; then
        iptables -D INPUT -i "$ACTIVE_IFACE" -j "$CHAIN" >/dev/null 2>&1
        iptables -D OUTPUT -o "$ACTIVE_IFACE" -j "$CHAIN" >/dev/null 2>&1
        iptables -D INPUT -i "$ACTIVE_IFACE" -j "$CHAIN_IN" >/dev/null 2>&1
        iptables -D OUTPUT -o "$ACTIVE_IFACE" -j "$CHAIN_OUT" >/dev/null 2>&1
        if ap_active_identity; then
            for table in $ADDED_ROUTES; do
                ip route del "$NET" dev "$ACTIVE_IFACE" table "$table" >/dev/null 2>&1
            done
            if [ "$ADDED_ADDRESS" = 1 ]; then
                ip addr del "$GW/24" dev "$ACTIVE_IFACE" >/dev/null 2>&1
            fi
            # Only the USB-verified interface raised by this service is changed. USB 5 V is not suspended.
            ip link set "$ACTIVE_IFACE" down >/dev/null 2>&1 ||
                echo "AP_LINK_DOWN_FAILED iface=$ACTIVE_IFACE"
        fi
        ap_record_radio_stop "$stop_reason" || :
        # Read-only evidence comes after disconnect; child startup must not postpone it.
        ap_java "$PROVIDER_JAR" kr.ioniq5.usbcp.UsbPowerEvidence "$ACTIVE_IFACE" "$ACTIVE_TOKEN" STOPPING || :
    fi
    ACTIVE_IFACE=
    ACTIVE_TOKEN=
    ACTIVE_IFINDEX=
    LINK_STARTED=0
    ADDED_ADDRESS=0
    ADDED_ROUTES=
    return 0
}

confirmed_beacon_disabled() {
    local file="$TMP_DIR/beacon-disabled" iface index pid stamp extra now rest live reply
    [ -f "$file" ] && [ ! -L "$file" ] && read -r iface index pid stamp extra < "$file" || return 1
    [ -z "$extra" ] && [ "$iface" = "$ACTIVE_IFACE" ] && [ "$index" = "$ACTIVE_IFINDEX" ] || return 1
    ap_valid_pid "$pid" && read -r live < "$TMP_DIR/hostapd.pid" && [ "$pid" = "$live" ] || return 1
    case "$stamp" in ''|*[!0-9]*|0?*) return 1;; esac
    [ "${#stamp}" -le 9 ] && read -r now rest < /proc/uptime || return 1
    now=${now%%.*}
    [ "$stamp" -le "$now" ] && [ "$((now-stamp))" -le 15 ] && ap_active_identity || return 1
    reply=$(ap_java "$PROVIDER_JAR" kr.ioniq5.usbcp.Provider beacon-disabled "$iface" "$index" "$pid") || return 1
    [ "$reply" = BEACON_DISABLED ]
}

start_dhcp() {
    ap_start_logged dnsmasq /system/bin/dnsmasq --keep-in-foreground --no-poll --no-resolv --port=0 \
        --interface="$ACTIVE_IFACE" --dhcp-alternate-port=1067,68 --dhcp-broadcast --log-dhcp \
        --dhcp-range=192.168.43.10,192.168.43.100,12h --dhcp-option=3 --dhcp-option=6,192.168.43.1 \
        --user=wifi --group=wifi --pid-file="$TMP_DIR/dnsmasq.pid" --dhcp-leasefile="$TMP_DIR/leases/dnsmasq.leases"
}

recover_dhcp() {
    # Keep the beacon and existing associations alive if just the lease server dies.
    # Wait for the owning wrapper to finish before publishing another child's PID.
    ap_child_live "${DNSMASQ_WRAPPER:-}" && return
    if ap_valid_pid "${DNSMASQ_WRAPPER:-}"; then wait "$DNSMASQ_WRAPPER" 2>/dev/null || :; fi
    ap_active_identity && ap_running hostapd && ! ap_power_gate && start_dhcp
}

healthy_radio() {
    local index netdev="/sys/class/net/$ACTIVE_IFACE"
    AP_HEALTH_REASON=
    [ -n "$ACTIVE_IFACE" ] || return 1
    if [ ! -d "$netdev" ]; then AP_HEALTH_REASON=INTERFACE_GONE
    elif ! read -r index < "$netdev/ifindex"; then AP_HEALTH_REASON=IFINDEX_UNREADABLE
    elif [ "$index" != "$ACTIVE_IFINDEX" ]; then AP_HEALTH_REASON=IFINDEX_CHANGED
    # No associated phone can mean no carrier. Only a cleared IFF_UP bit is a
    # down interface when the AP and its address still appear to be present.
    elif interface_admin_down "$ACTIVE_IFACE"; then AP_HEALTH_REASON=LINK_ADMIN_DOWN
    elif ! ap_running hostapd; then AP_HEALTH_REASON=HOSTAPD_LOST
    elif confirmed_beacon_disabled; then AP_HEALTH_REASON=BEACON_DISABLED
    else
        if ! ip -4 addr show dev "$ACTIVE_IFACE" | grep -Fq "inet $GW/24 "; then
            if ! ap_active_identity; then AP_HEALTH_REASON=IDENTITY_UNVERIFIED; return 1; fi
            if ! ensure_address; then AP_HEALTH_REASON=IPV4_RESTORE_FAILED; return 1; fi
        fi
        if ! ap_running dnsmasq; then AP_HEALTH_REASON=DNSMASQ_LOST; return 1; fi
        return 0
    fi
    return 1
}

run_radio() {
    ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
    read_credentials || { ap_phase CONFIG_INVALID; return 1; }
    prepare_hostapd || { ap_phase HOSTAPD_PATCH_FAILED; return 1; }
    write_radio_config || { ap_phase AP_PERMISSION_FAILED; return 1; }
    radio_available || return 1
    if ! ip link set "$ACTIVE_IFACE" up; then
        sleep 2
        ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
        radio_available || return 1
        ip link set "$ACTIVE_IFACE" up || { ap_phase NETWORK_SETUP_FAILED; return 1; }
    fi
    LINK_STARTED=1
    sleep 2
    ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
    ap_active_identity && ensure_address || { ap_phase NETWORK_SETUP_FAILED; return 1; }
    ap_phase HOSTAPD_STARTING
    ap_start_logged hostapd "$TMP_DIR/hostapd_usb" -e "$WORK/entropy.bin" "$WORK/hostapd.conf" || return 1
    sleep 2
    ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
    ap_running hostapd || { ap_phase HOSTAPD_EXITED; return 1; }
    ap_active_identity && open_network || { ap_phase NETWORK_SETUP_FAILED; return 1; }
    ap_phase DHCP_STARTING
    ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
    # This adapter firmware redirects DHCP to port 1067. Android's dnsmasq also
    # needs a persistent netd-style stdin pipe (provided by ap_start_logged).
    start_dhcp || { ap_phase DHCP_RECOVERING; return 0; }
    sleep 1
    ap_power_gate && { ap_phase HU_POWER_OFF; return 2; }
    ap_running hostapd || { ap_phase HOSTAPD_EXITED; return 1; }
    ap_running dnsmasq || { ap_phase DHCP_RECOVERING; return 0; }
    ap_phase SERVICES_RUNNING
    ap_java "$PROVIDER_JAR" kr.ioniq5.usbcp.UsbPowerEvidence "$ACTIVE_IFACE" "$ACTIVE_TOKEN" ACTIVE || :
}

[ "$(getprop ro.build.product)" = NEEV.KOR.0000.V039.001.260902 ] &&
    [ "$(getprop ro.board.platform)" = tcc803x ] && [ "$(cat /proc/sys/kernel/osrelease)" = 3.18.24-tcc ] || startup_fail TARGET_MISMATCH
[ ! -e "$BASE/use-existing-ap" ] && [ ! -L "$BASE/use-existing-ap" ] || startup_fail EXISTING_AP_CONFLICT
prepare_paths || startup_fail PREPARE_PATHS
ap_manual_recovery_init || startup_fail MANUAL_RECOVERY_INVALID
exec >> "$TMP_DIR/daemon_stdout.log" 2>&1
echo "AP_STARTUP version=$AP_SERVICE_VERSION phase=PRIVATE_LOG_READY"
echo $$ > "$TMP_DIR/daemon.pid" || startup_fail PID_WRITE
ap_phase STARTING
trap 'ap_power_stop; stop_radio SERVICE_SIGNAL; exit 0' HUP INT TERM
ap_stop_children || { ap_phase STOP_TIMEOUT; startup_fail STOP_TIMEOUT; }
ap_external_setting
case "$EXTERNAL_DONGLE" in
    ON) ;;
    OFF) ap_phase EXTERNAL_DONGLE_OFF;;
    *) ap_phase EXTERNAL_CONFIG_INVALID;;
esac
if [ "$EXTERNAL_DONGLE" != ON ]; then
    # A disabled service stays alive without loading drivers or starting a radio.
    # NEMESIS must not repeatedly restart a successfully disabled service.
    while :; do sleep 30 & wait $!; done
fi
check_assets || { ap_phase VENDOR_ASSETS_INVALID; startup_fail VENDOR_ASSETS_INVALID; }
PRELOAD_DEFERRED=0
if [ "${MANUAL_RECOVERY_PENDING:-0}" = 1 ] || ap_power_gate checkpoint; then
    # A same-boot restart after the driver-door stop must leave the radio alone.
    # Read the durable checkpoint here without starting the OEM reader before Android.
    PRELOAD_DEFERRED=1
else
    preload_drivers
fi
ap_phase WAIT_ANDROID
while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done
echo "AP_STARTUP version=$AP_SERVICE_VERSION phase=ANDROID_READY"
ap_power_start
while :; do
    if ap_power_gate; then
        if [ -n "$ACTIVE_IFACE" ]; then
            stop_radio POWER_PAUSE || { sleep 3; continue; }
        fi
        ap_phase HU_POWER_OFF
        POWER_WAS_OFF=1
        sleep 1 & wait $!
        continue
    fi
    if [ "${POWER_WAS_OFF:-0}" = 1 ]; then
        # Same OS boot, same credentials: an actual newer OEM ON is sufficient.
        # Do not require an already-connected CarPlay phone to restart the AP.
        POWER_WAS_OFF=0
        echo "AP_POWER_RESUME source=${POWER_DECISION_SOURCE:-UNKNOWN} decision_ns=${POWER_LATEST_NS:-0}"
    fi
    if ! ap_manual_recovery_ready; then
        ap_phase WAIT_POWER_READER
        sleep 3 & wait $!
        continue
    fi
    if [ "$PRELOAD_DEFERRED" = 1 ]; then
        preload_drivers
        PRELOAD_DEFERRED=0
    fi
    if healthy_radio; then
        ap_phase SERVICES_RUNNING
        sleep 3 & wait $!
        continue
    fi
    if [ "$AP_HEALTH_REASON" = DNSMASQ_LOST ]; then
        ap_phase DHCP_RECOVERING
        recover_dhcp
        sleep 3 & wait $!
        continue
    fi
    if [ -n "$ACTIVE_IFACE" ]; then
        stop_radio "$AP_HEALTH_REASON" || { sleep 3; continue; }
    fi
    family=$(adapter_family)
    case "$family" in
        '') ap_phase WAIT_DONGLE;;
        ambiguous) ap_phase IDENTITY_REJECTED;;
        *)
            if ! load_driver "$family"; then
                ap_phase "${AP_DRIVER_FAILURE_PHASE:-DRIVER_FAILED}"
            elif select_usb_primary; then
                ACTIVE_IFACE=$SELECT_IFACE; ACTIVE_TOKEN=$SELECT_TOKEN; ACTIVE_IFINDEX=$SELECT_INDEX
                ap_phase DEVICE_VERIFIED
                if ! run_radio; then stop_radio; sleep 7; fi
            fi;;
    esac
    sleep 3 & wait $!
done
