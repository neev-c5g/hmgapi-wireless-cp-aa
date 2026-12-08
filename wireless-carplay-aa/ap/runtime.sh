#!/system/bin/sh
# Runtime helpers for the owned USB AP. No actions happen merely by sourcing.
ap_notice() {
    am broadcast -a com.hkmc.intent.action.TOAST -e com.hkmc.intent.extra.TOAST_MESSAGE "$1" --ez com.hkmc.intent.extra.TOAST_POPUPSHOWING true >/dev/null 2>&1 || :
}
ap_verifier_reason() {
    case "$1" in
        PRIMARY_PROC_MISSING|PROC_DRIVER_CONFLICT|NETDEV_MISSING|IFINDEX_UNREADABLE|IFINDEX_INVALID|PRIMARY_AMBIGUOUS|VERIFIER_ERROR) return 0;;
        USB_PARENT_OUTSIDE_SYS|USB_ID_UNSUPPORTED|USB_PARENT_NOT_FOUND|USB_TOPOLOGY_UNKNOWN|USB_BUS_UNREADABLE|USB_DRIVER_AMBIGUOUS|USB_MULTIPLE_BOUND|USB_DRIVER_UNBOUND|USB_ID_CHANGED|USB_SYSFS_IO|USB_LOOKUP_UNKNOWN) return 0;;
        *) return 1;;
    esac
}
ap_java_name() {
    case "$1" in ''|[!A-Za-z]*|*[!A-Za-z0-9_]*) return 1;; esac
    [ "${#1}" -le 64 ] || return 1
    # A lowercase SHA-256 identity token is never a diagnostic identifier.
    case "$1" in *[!0-9a-f]*) return 0;; esac
    [ "${#1}" -lt 64 ]
}
ap_store_record() {
    local record=$2 file="$BASE/$1" temp="$BASE/.$1.$$.new"
    [ -d "$BASE" ] && [ ! -L "$BASE" ] && [ ! -L "$file" ] || return 1
    [ ! -e "$file" ] || [ -f "$file" ] || return 1
    [ ! -e "$temp" ] && [ ! -L "$temp" ] || return 1
    (umask 077; set -C; echo "$record" > "$temp") || return 1
    mv "$temp" "$file" || { rm -f "$temp"; return 1; }
}
ap_store_verifier_fault() {
    [ "${AP_LAST_SAVED_FAULT:-}" != "$1" ] || return 0
    ap_store_record verifier-fault-0.1.7.txt "$1" || return 1
    AP_LAST_SAVED_FAULT=$1
}
ap_record_radio_stop() {
    local reason=$1 uptime rest
    case "$reason" in
        POWER_PAUSE|SERVICE_SIGNAL|INTERFACE_GONE|IFINDEX_UNREADABLE|IFINDEX_CHANGED|LINK_ADMIN_DOWN|HOSTAPD_LOST|BEACON_DISABLED|DNSMASQ_LOST|IDENTITY_UNVERIFIED|IPV4_RESTORE_FAILED) ;;
        *) return 0;;
    esac
    read -r uptime rest < /proc/uptime || return 1
    uptime=${uptime%%.*}
    case "$uptime" in ''|0?*|*[!0-9]*) return 1;; esac
    [ "${#uptime}" -le 9 ] || return 1
    # Unplugging the adapter to reinsert the installer must preserve earlier
    # observations, including process loss, power or an administratively down link.
    local record="AP_RADIO_STOP $reason $uptime"
    echo "$record"
    ap_store_record "ap-last-stop-0.1.7-$reason.txt" "$record"
}
ap_verifier_fault() {
    local record=$1 method
    case "$record" in "VERIFIER_FAULT "*) ;; *) return 1;; esac
    case "$record" in *[!A-Za-z0-9_.\ ]*) return 1;; esac
    set -- $record
    [ "$#" = 4 ] && [ "$record" = "VERIFIER_FAULT $2 $3 $4" ] || return 1
    case "$2" in VERIFY|IFINDEX|USB_LOOKUP|USB_RECHECK|TOKEN) ;; *) return 1;; esac
    case "$4" in SafeInterface.*|UsbIds.*) method=${4#*.};; *) return 1;; esac
    ap_java_name "$3" && ap_java_name "$method" || return 1
    SELECT_FAULT_LABEL=$2/$3
    SELECT_REASON=VERIFIER_FAULT
    ap_store_verifier_fault "$record" || :
    return 0
}
ap_phase() {
    case "$1" in ''|*[!A-Z0-9_]*) return 1;; esac
    local detail=${2:-}
    case "$detail" in
        VERIFIER_FAULT)
            [ "$1" = WLAN0_UNVERIFIED ] && [ -n "${SELECT_FAULT_LABEL:-}" ] || return 1
            detail=$SELECT_FAULT_LABEL;;
        ''|REALTEK_PRIMARY_MISSING|PRIMARY_BUSY_OR_UNREADABLE|SIBLING_BUSY_OR_UNREADABLE|IDENTITY_CHANGED|JAVA_EXEC|JAVA_NO_RESULT|JAVA_OUTPUT_INVALID) ;;
        *) ap_verifier_reason "$detail" || return 1;;
    esac
    [ "${AP_PHASE:-}" = "$1" ] && [ "${AP_PHASE_DETAIL:-}" = "$detail" ] && return 0
    AP_PHASE=$1
    AP_PHASE_DETAIL=$detail
    echo "STATE=$AP_PHASE" > "$TMP_DIR/service-state.txt"
    # Older diagnostics parse the entire service-state.txt as one STATE line.
    # Publish a self-contained state/reason pair separately for current readers.
    echo "STATE=$AP_PHASE${detail:+ REASON=$detail}" > "$TMP_DIR/service-detail.new" &&
        mv "$TMP_DIR/service-detail.new" "$TMP_DIR/service-detail.txt"
    echo "AP_EVENT state=$AP_PHASE${detail:+ reason=$detail}"
    if [ "$AP_PHASE" = WAIT_DONGLE ] || [ "$AP_PHASE" = SERVICES_RUNNING ]; then
        AP_FAILURE_NOTIFIED=0
        return 0
    fi
    local failures=" DRIVER_FAILED WLAN0_UNVERIFIED USB_INTERFACE_IN_USE VENDOR_ASSETS_INVALID HOSTAPD_EXITED DNSMASQ_EXITED STOP_TIMEOUT IDENTITY_REJECTED HOSTAPD_PATCH_FAILED NETWORK_SETUP_FAILED AP_PERMISSION_FAILED CONFIG_MISSING CONFIG_INVALID "
    case "$failures" in
        *" $AP_PHASE "*)
            if [ "${AP_FAILURE_NOTIFIED:-0}" = 0 ]; then
                AP_FAILURE_NOTIFIED=1
                ap_notice "USB Wi-Fi 시작 실패: $AP_PHASE${detail:+ ($detail)}"
            fi;;
    esac
}
# The USB Wi-Fi package runs Dalvik against the head unit's standard data and
# framework paths. HMG-API supplies a service-specific ANDROID_DATA; explicitly
# use the same environment for our short-lived interface and power readers.
ap_java() (
    classpath=$1
    class=$2
    shift 2
    unset LD_PRELOAD
    if [ -z "${BOOTCLASSPATH:-}" ] && [ -r /init.environ.rc ]; then
        while read -r prefix name value; do
            if [ "$prefix" = export ] && [ "$name" = BOOTCLASSPATH ] && [ -n "$value" ]; then
                export BOOTCLASSPATH="$value"; break
            fi
        done < /init.environ.rc
    fi
    export ANDROID_ROOT=/system ANDROID_DATA=/data CLASSPATH="$classpath"
    exec /system/bin/app_process.hmgapi-stock -Xint /system/bin "$class" "$@"
)
ap_guard() {
    ap_java "$PROVIDER_JAR" kr.ioniq5.usbcp.SafeInterface "$@"
}
ap_select() {
    local selection status newline='
'
    SELECT_IFACE=; SELECT_INDEX=; SELECT_TOKEN=; SELECT_FAULT_LABEL=
    SELECT_REASON=JAVA_OUTPUT_INVALID
    # A marker preserves any extra output lines through command substitution.
    selection=$(ap_guard; status=$?; echo .; exit "$status")
    status=$?
    selection=${selection%.}
    selection=${selection%"$newline"}
    if [ "$status" != 0 ]; then
        # Dalvik can be killed after it has printed a complete rejection.
        case "$status" in
            1|137)
                if ap_verifier_reason "$selection"; then
                    SELECT_REASON=$selection
                elif ap_verifier_fault "$selection"; then
                    :
                elif [ "$status" = 137 ]; then
                    SELECT_REASON=JAVA_EXEC
                elif [ -z "$selection" ]; then
                    SELECT_REASON=JAVA_NO_RESULT
                fi;;
            *) SELECT_REASON=JAVA_EXEC;;
        esac
        return 1
    fi
    [ -n "$selection" ] || { SELECT_REASON=JAVA_NO_RESULT; return 1; }
    case "$selection" in ''|*[!a-z0-9\ ]*) return 1;; esac
    set -- $selection
    [ "$#" = 3 ] || return 1
    case "$1" in wlan0|rtwlan0) ;; *) return 1;; esac
    case "$2" in ''|0*|*[!0-9]*) return 1;; esac
    [ "${#2}" -le 10 ] || return 1
    case "$3" in ''|*[!0-9a-f]*) return 1;; esac
    [ "${#3}" = 64 ] || return 1
    [ "$selection" = "$1 $2 $3" ] || return 1
    SELECT_IFACE=$1; SELECT_INDEX=$2; SELECT_TOKEN=$3; SELECT_REASON=
}
ap_active_identity() {
    [ -n "$ACTIVE_IFACE" ] && [ -n "$ACTIVE_TOKEN" ] || return 1
    ap_guard check "$ACTIVE_IFACE" "$ACTIVE_TOKEN" >/dev/null 2>&1
}
ap_external_setting() {
    # This package always uses the external dongle, including after upgrade.
    EXTERNAL_DONGLE=ON
}
# Only explicit recovery of a stopped AP installs this private request. Normal
# automatic boot has no request for this boot and keeps its existing behavior.
ap_manual_recovery_init() {
    MANUAL_RECOVERY_PENDING=0
    local request="$BASE/manual-ap-recovery" meta requested_boot requested_at extra boot now rest
    [ ! -e "$request" ] && [ ! -L "$request" ] && return 0
    [ -d "$BASE" ] && [ ! -L "$BASE" ] && [ -f "$request" ] && [ ! -L "$request" ] || return 1
    meta=$(ls -l "$request") || return 1
    set -- $meta
    [ "$#" -ge 7 ] && [ "$1" = -rw------- ] || return 1
    case "$2" in root|0) ;; *) return 1;; esac
    case "$4" in ''|*[!0-9]*|0?*) return 1;; esac
    [ "${#4}" -le 3 ] && [ "$4" -le 128 ] || return 1
    exec 7< "$request" || return 1
    read -r requested_boot requested_at extra <&7 || { exec 7<&-; return 1; }
    [ -z "$extra" ] || { exec 7<&-; return 1; }
    extra=
    if read -r extra <&7 || [ -n "$extra" ]; then exec 7<&-; return 1; fi
    exec 7<&-
    ap_boot_id_valid "$requested_boot" || return 1
    case "$requested_at" in ''|*[!0-9]*|0?*) return 1;; esac
    [ "${#requested_at}" -le 9 ] || return 1
    read -r boot < /proc/sys/kernel/random/boot_id || return 1
    ap_boot_id_valid "$boot" || return 1
    # Retain the record as evidence but do not alter normal boots that follow it.
    [ "$requested_boot" = "$boot" ] || return 0
    read -r now rest < /proc/uptime || return 1
    now=${now%%.*}
    case "$now" in ''|*[!0-9]*|0?*) return 1;; esac
    [ "${#now}" -le 9 ] && [ "$requested_at" -le "$now" ] || return 1
    MANUAL_RECOVERY_AFTER=$now
    MANUAL_RECOVERY_PENDING=1
    echo "AP_MANUAL_RECOVERY state=WAIT_POWER_READER"
}
ap_manual_recovery_ready() {
    [ "${MANUAL_RECOVERY_PENDING:-0}" = 1 ] || return 0
    # ap_power_gate has just sampled the current reader. Never accept the old
    # reader's still-fresh ON file from the same second as this service start.
    [ "${POWER_READER_DIAG:-}" = VALID ] && [ "${POWER_OBSERVED:-}" = ON ] &&
        [ "${POWER_READER_STAMP:-0}" -gt "$MANUAL_RECOVERY_AFTER" ] || return 1
    MANUAL_RECOVERY_PENDING=0
    echo "AP_MANUAL_RECOVERY state=POWER_CONFIRMED"
}
ap_power_start() {
    ap_child_live "${POWER_PID:-}" && return 0
    if ap_valid_pid "${POWER_PID:-}"; then wait "$POWER_PID" 2>/dev/null || :; fi
    # Keep the same-boot OFF checkpoint across reader/service restarts.
    # The reader validates its boot ID and atomically replaces this record.
    # APKs load the OEM automotive library through their boot/shared libraries.
    # app_process has no APK manifest; make that dependency explicit only for
    # this reader, without changing the AP provider or the inherited boot path.
    ap_java "$PROVIDER_JAR:/system/framework/automotive.jar" kr.ioniq5.usbcp.HeadUnitPower &
    POWER_PID=$!
}
ap_power_stop() {
    local rounds=0
    ap_child_live "${POWER_PID:-}" && kill "$POWER_PID" 2>/dev/null
    while ap_child_live "${POWER_PID:-}" && [ "$rounds" -lt 3 ]; do
        sleep 1; rounds=$((rounds+1))
    done
    ap_child_live "${POWER_PID:-}" && kill -9 "$POWER_PID" 2>/dev/null
    if ap_valid_pid "${POWER_PID:-}"; then wait "$POWER_PID" 2>/dev/null || :; fi
    POWER_PID=
}
ap_ns_valid() {
    local digits=$1 seconds count=0 now rest
    case "$digits" in ''|*[!0-9]*|0?*) return 1;; esac
    [ "${#digits}" -le 18 ] || return 1
    read -r now rest < /proc/uptime || return 1
    now=${now%%.*}
    case "$now" in ''|*[!0-9]*) return 1;; esac
    [ "${#now}" -le 9 ] || return 1
    # Never feed elapsed nanoseconds to KitKat's potentially 32-bit shell.
    seconds=$digits
    while [ "$count" -lt 9 ]; do seconds=${seconds%?}; count=$((count+1)); done
    [ "${seconds:-0}" -le "$now" ]
}
ap_ns_after() {
    # Both inputs have already been validated as canonical decimal integers.
    [ "${#1}" -gt "${#2}" ] && return 0
    [ "${#1}" -eq "${#2}" ] && [ "$1" \> "$2" ]
}
ap_power_sample() {
    local stamp value raw record_boot decision reason extra now rest boot
    POWER_OBSERVED=UNKNOWN; POWER_OBSERVED_NS=0; POWER_READER_STAMP=0
    POWER_READER_DIAG=ABSENT; POWER_READER_REASON=UNKNOWN
    if [ "${1:-}" != checkpoint ]; then
        ap_child_live "${POWER_PID:-}" || ap_power_start
    fi
    [ -f "$TMP_DIR/door-power-state" ] && [ ! -L "$TMP_DIR/door-power-state" ] || return
    POWER_READER_DIAG=INVALID
    read -r stamp value raw record_boot decision reason extra < "$TMP_DIR/door-power-state" || return
    [ -z "$extra" ] || return
    read -r boot < /proc/sys/kernel/random/boot_id || return
    ap_boot_id_valid "$boot" && ap_boot_id_valid "$record_boot" || return
    ap_ns_valid "$decision" || return
    case "$stamp" in ''|*[!0-9]*|0?*) return;; esac
    case "$reason" in ''|*[!A-Z_]*) return;; esac
    case "$raw" in unknown) ;; ''|*[!0-9]*) return;; esac
    [ "${#stamp}" -le 9 ] || return
    if [ "$record_boot" != "$boot" ]; then
        # A head-unit reboot can also occur while parked. An earlier door
        # shutdown holds across reboot, but its monotonic timestamp belongs to
        # that prior OS. Only the new boot's ignition evidence can release it.
        [ "$value" = OFF ] && [ "$reason" = IGN_OFF_DRIVER_DOOR ] && [ "$decision" != 0 ] || return
        POWER_OBSERVED=OFF; POWER_OBSERVED_NS=0; POWER_READER_DIAG=PRIOR_BOOT
        POWER_READER_REASON=$reason
        return
    fi
    read -r now rest < /proc/uptime || return
    now=${now%%.*}
    [ "$stamp" -le "$now" ] || return
    # A current-boot door stop has no heartbeat expiry.
    # An ON observation needs a live, fresh reader and a stable decision time.
    if [ "$value" = OFF ]; then
        [ "$reason" = IGN_OFF_DRIVER_DOOR ] && [ "$decision" != 0 ] || return
    elif [ "$value" = ON ]; then
        case "$reason" in IGN_ON|IGN_OFF_WAIT_DOOR|INPUT_UNCONFIRMED) ;; *) return;; esac
        POWER_READER_DIAG=STALE
        ap_child_live "${POWER_PID:-}" && [ "$((now-stamp))" -le 6 ] || return
    else return
    fi
    POWER_OBSERVED=$value; POWER_OBSERVED_NS=$decision; POWER_READER_STAMP=$stamp
    POWER_READER_DIAG=VALID; POWER_READER_REASON=$reason
}
ap_boot_id_valid() {
    local remaining=$1 field size
    for size in 8 4 4 4; do
        field=${remaining%%-*}
        [ "${#field}" = "$size" ] || return 1
        case "$field" in *[!0-9a-f]*) return 1;; esac
        case "$remaining" in *-*) remaining=${remaining#*-};; *) return 1;; esac
    done
    [ "${#remaining}" = 12 ] || return 1
    case "$remaining" in *[!0-9a-f]*) return 1;; esac
    return 0
}
ap_power_choose() {
    local state=$1 stamp=$2
    if ap_ns_after "$stamp" "${POWER_LATEST_NS:-0}" ||
            { [ "$stamp" = "${POWER_LATEST_NS:-0}" ] && [ "$state" = OFF ]; }; then
        POWER_LATEST_NS=$stamp
        POWER_DECISION_SOURCE=${3:-UNKNOWN}
        case "$state" in OFF) POWER_PAUSED=1;; ON) POWER_PAUSED=0;; esac
    fi
}
ap_power_trace_file() (
    # Open/close for every append. Renaming inherited stdout would leave the
    # reader writing to the old inode; these two files have no persistent FD.
    umask 077
    local line=$1 file="$TMP_DIR/power-decision.log" backup="$TMP_DIR/power-decision.log.1" size=0 old=0
    [ -d "$TMP_DIR" ] && [ ! -L "$TMP_DIR" ] || return 0
    [ "${#line}" -le 2048 ] || return 0
    case "$line" in *[!A-Z_a-z0-9=\ ]*) return 0;; esac
    for candidate in "$file" "$backup"; do
        [ ! -L "$candidate" ] || return 0
        if [ -e "$candidate" ]; then
            [ -f "$candidate" ] || return 0
            # Verified NEEV KitKat toolbox layout: permissions owner group
            # size date time name. This target has neither wc nor printf.
            old=$(ls -l "$candidate") || return 0
            set -- $old
            [ "$#" -ge 7 ] || return 0
            case "$1" in -*) ;; *) return 0;; esac
            old=$4
            case "$old" in ''|*[!0-9]*) return 0;; esac
            [ "${#old}" -le 9 ] || return 0
            if [ "$old" -gt 65536 ]; then rm -f "$candidate" || return 0; old=0; fi
            chmod 600 "$candidate" 2>/dev/null || [ ! -e "$candidate" ] || return 0
        else old=0
        fi
        [ "$candidate" != "$file" ] || size=$old
    done
    if [ "$((size+${#line}+1))" -gt 65536 ]; then
        rm -f "$backup" && mv "$file" "$backup" || return 0
    fi
    # This target shell has no printf. Prefix/character checks above exclude
    # echo flags, backslashes and line breaks, so echo is literal here.
    echo "$line" >> "$file" || return 0
    chmod 600 "$file" 2>/dev/null || :
    return 0
)
ap_power_trace() {
    # Stable decision times, fixed categories only. Polling an unchanged input
    # must not create a new event or flood the persistent supervisor log.
    local line="paused=${POWER_PAUSED:-0} source=${POWER_DECISION_SOURCE:-BASELINE} decision_ns=${POWER_LATEST_NS:-0} event=${POWER_EVENT_DIAG:-NONE} event_ns=${POWER_EVENT_DIAG_NS:-0} reader=${POWER_READER_DIAG:-SKIPPED} reader_state=${POWER_OBSERVED:-UNKNOWN} reader_ns=${POWER_OBSERVED_NS:-0} reader_reason=${POWER_READER_REASON:-UNKNOWN}"
    [ "${AP_POWER_DIAG_LAST:-}" = "$line" ] && return 0
    AP_POWER_DIAG_LAST=$line
    ap_power_trace_file "AP_POWER_DECISION $line" 2>/dev/null || :
}
ap_power_gate() {
    # Both checkpoints originate in the BCM reader. Only a confirmed door
    # decision may stop a running AP. Missing inputs retain the last decision.
    local event_boot event_ns event_state extra boot
    POWER_EVENT_DIAG=NONE; POWER_EVENT_DIAG_NS=0
    POWER_READER_DIAG=SKIPPED; POWER_READER_REASON=UNKNOWN
    POWER_OBSERVED=UNKNOWN; POWER_OBSERVED_NS=0
    if [ -e "$TMP_DIR/door-power-event" ] || [ -L "$TMP_DIR/door-power-event" ]; then
        POWER_EVENT_SEEN=1
        if [ -f "$TMP_DIR/door-power-event" ] && [ ! -L "$TMP_DIR/door-power-event" ] &&
                read -r event_boot event_ns event_state extra < "$TMP_DIR/door-power-event" &&
                read -r boot < /proc/sys/kernel/random/boot_id && [ -z "$extra" ] &&
                ap_boot_id_valid "$event_boot" && ap_boot_id_valid "$boot"; then
            if [ "$event_boot" != "$boot" ]; then
                POWER_EVENT_SEEN=0
                POWER_EVENT_DIAG=OLD_BOOT
            else
                [ "$event_ns" != 0 ] && ap_ns_valid "$event_ns" || event_state=INVALID
                case "$event_state" in
                    OFF|ON) POWER_EVENT_DIAG=VALID_$event_state; POWER_EVENT_DIAG_NS=$event_ns
                        ap_power_choose "$event_state" "$event_ns" EVENT;;
                    *) POWER_EVENT_DIAG=INVALID;;
                esac
            fi
        else POWER_EVENT_DIAG=INVALID
        fi
    elif [ "${POWER_EVENT_SEEN:-0}" = 1 ]; then POWER_EVENT_DIAG=REMOVED
    fi
    ap_power_sample "$@"
    case "$POWER_OBSERVED" in ON|OFF) ap_power_choose "$POWER_OBSERVED" "$POWER_OBSERVED_NS" READER;; esac
    ap_power_trace
    [ "${POWER_PAUSED:-0}" = 1 ]
}
ap_valid_pid() {
    case "$1" in ''|*[!0-9]*) return 1;; esac
    [ "${#1}" -le 9 ] && [ "$1" -gt 1 ]
}
ap_child_live() {
    local key value rest parent='' state=''
    ap_valid_pid "$1" || return 1
    [ -r "/proc/$1/status" ] || return 1
    while read -r key value rest; do
        case "$key" in PPid:) parent=$value;; State:) state=$value;; esac
    done < "/proc/$1/status"
    [ "$parent" = "$$" ] && [ "$state" != Z ] && [ -n "$state" ]
}
ap_log_process() {
    local pid=$1 f0 f1 f2
    ap_valid_pid "$pid" || return 1
    [ "$pid" != "$$" ] || return 1
    f0=$(readlink "/proc/$pid/fd/0" 2>/dev/null)
    f1=$(readlink "/proc/$pid/fd/1" 2>/dev/null)
    f2=$(readlink "/proc/$pid/fd/2" 2>/dev/null)
    case "$f0 $f1 $f2" in *"$TMP_DIR/hostapd.log"*|*"$TMP_DIR/dnsmasq.log"*|*"$TMP_DIR/dnsmasq.fifo"*) return 0;; esac
    return 1
}
ap_stop_children() {
    local p pid remaining rounds=0
    # Also handles descendants left by the prior package version; never killall.
    for p in /proc/[0-9]*; do
        pid=${p##*/}
        ap_log_process "$pid" && kill "$pid" 2>/dev/null
    done
    while [ "$rounds" -lt 5 ]; do
        remaining=0
        for p in /proc/[0-9]*; do
            pid=${p##*/}
            if ap_log_process "$pid"; then
                remaining=1
                [ "$rounds" -ge 3 ] && kill -9 "$pid" 2>/dev/null
            fi
        done
        [ "$remaining" = 0 ] && break
        sleep 1; rounds=$((rounds+1))
    done
    [ "$remaining" = 0 ] || return 1
    # Reap our wrapper/writer after its actual daemon is gone. Do not wait on
    # unrelated or still-running PIDs; child checks include PPid and zombie state.
    for pid in "${HOSTAPD_WRAPPER:-}" "${DNSMASQ_WRAPPER:-}"; do
        ap_valid_pid "$pid" || continue
        ap_child_live "$pid" && kill "$pid" 2>/dev/null
        if ! ap_child_live "$pid"; then wait "$pid" 2>/dev/null || :; fi
    done
    return 0
}
ap_start_logged() {
    local kind=$1; shift
    case "$kind" in hostapd|dnsmasq) ;; *) return 1;; esac
    rm -f "$TMP_DIR/$kind.pid" "$TMP_DIR/$kind.exit"
    : > "$TMP_DIR/$kind.log" || return 1
    (
        if [ "$kind" = dnsmasq ]; then
            # Android dnsmasq listens for netd's update_ifaces command on stdin.
            # This car has neither mknod nor mkfifo. Use a real anonymous pipe,
            # never a regular-file fallback lacking a persistent control channel.
            ap_dns_writer 2>> "$TMP_DIR/dnsmasq.log" | "$@" >> "$TMP_DIR/$kind.log" 2>&1 &
        else
            "$@" >> "$TMP_DIR/$kind.log" 2>&1 &
        fi
        child=$!
        echo "$child" > "$TMP_DIR/$kind.pid"
        wait "$child"
        code=$?
        echo "$code" > "$TMP_DIR/$kind.exit"
        echo "AP_CHILD_EXIT kind=$kind code=$code"
    ) &
    case "$kind" in hostapd) HOSTAPD_WRAPPER=$!;; dnsmasq) DNSMASQ_WRAPPER=$!;; esac
}
ap_dns_writer() {
    local count=0 expected
    echo -n "update_ifaces:$ACTIVE_IFACE" || return 1
    # $! for the background pipeline is dnsmasq, its last process. Its PID can
    # be published before that child redirects fd1. Allow both publication and
    # the owned log descriptor to become visible before the lifecycle loop.
    while ! ap_running dnsmasq; do
        [ -f "$TMP_DIR/dnsmasq.exit" ] && return 0
        [ "$count" -ge 3 ] && return 0
        sleep 1; count=$((count+1))
    done
    read -r expected < "$TMP_DIR/dnsmasq.pid" || return
    while ap_daemon_pid_live dnsmasq "$expected"; do sleep 1; done
}
ap_running() {
    local pid
    [ -f "$TMP_DIR/$1.pid" ] || return 1
    read -r pid < "$TMP_DIR/$1.pid" || return 1
    ap_daemon_pid_live "$1" "$pid"
}
ap_daemon_pid_live() {
    local fd
    ap_valid_pid "$2" || return 1
    fd=$(readlink "/proc/$2/fd/1" 2>/dev/null)
    case "$fd" in "$TMP_DIR/$1.log"*) return 0;; esac
    return 1
}
