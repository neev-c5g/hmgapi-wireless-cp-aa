#!/system/bin/sh
# Candidate helper, not a standalone installer. The caller validates the
# signed kit, target and HMG conflicts and owns the global transaction.
PATH=/system/bin:/system/xbin:/data/nemesis/bin
export PATH
unset LD_PRELOAD
umask 077
USB=$1
KIT=$2
WORK=/data/nemesis/neev-usb-wifi
fail() { echo "AP_PREPARATION_ERROR=$1" >&2; exit 1; }
regular() { [ -f "$1" ] && [ ! -L "$1" ]; }
directory() { [ -d "$1" ] && [ ! -L "$1" ]; }
absent() { [ ! -e "$1" ] && [ ! -L "$1" ]; }
java_run() (
    classpath=$1; class=$2; shift 2
    if [ -z "${BOOTCLASSPATH:-}" ] && [ -r /init.environ.rc ]; then
        while read prefix name value; do
            if [ "$prefix" = export ] && [ "$name" = BOOTCLASSPATH ] && [ -n "$value" ]; then
                export BOOTCLASSPATH="$value"; break
            fi
        done < /init.environ.rc
    fi
    export CLASSPATH="$classpath" ANDROID_ROOT=/system ANDROID_DATA=/data
    exec /system/bin/app_process.hmgapi-stock -Xint /system/bin "$class" "$@"
)
[ "$#" = 2 ] && directory "$USB" && directory "$KIT" || fail ARGUMENTS
regular "$KIT/setup.jar" && regular "$KIT/vendor-import.jar" && regular "$KIT/provider.jar" || fail KIT
[ ! -L /data/nemesis ] && directory /data/nemesis || fail NEMESIS
if ! absent "$WORK"; then
    directory "$WORK" && directory "$WORK/config" && regular "$WORK/INSTALL_KIT" && regular "$WORK/INSTALL_STATE" || fail UNOWNED_WORKSPACE
    case "$(cat "$WORK/INSTALL_KIT")" in
        694f26d878769bb565564cba4f4cb7cd|UNIFIED_V1) ;;
        *) fail UNOWNED_WORKSPACE;;
    esac
    case "$(cat "$WORK/INSTALL_STATE")" in PREPARED|INSTALLED) ;; *) fail INCOMPLETE_WORKSPACE;; esac
    absent "$WORK/use-existing-ap" || fail EXISTING_AP_CONFLICT
    java_run "$KIT/provider.jar" kr.ioniq5.usbcp.ApIdentity preflight "$WORK/config/hotspot.conf" "$WORK/config/ap-identity" || fail CONFIG_CHECK
    # On an existing installation the importer verifies the installed files.
    # If its asset directory is missing, restore it from the pinned USB archive.
    java_run "$KIT/vendor-import.jar" kr.ioniq5.publiccp.VendorAssets "$USB" install || fail VENDOR_INSTALL
    echo 'AP_PREPARATION_EXISTING_VERIFIED'
    exit 0
fi
# Check all three vendor artifacts before creating the private workspace.
java_run "$KIT/vendor-import.jar" kr.ioniq5.publiccp.VendorAssets "$USB" check || fail VENDOR_CHECK
mkdir "$WORK" && chmod 700 "$WORK" || fail WORKSPACE
echo 'UNIFIED_V1' > "$WORK/INSTALL_KIT" && sync || fail RECEIPT
echo 'PREPARING' > "$WORK/INSTALL_STATE" && sync || fail RECEIPT
mkdir "$WORK/config" && chmod 700 "$WORK/config" || fail CONFIG
java_run "$KIT/setup.jar" kr.ioniq5.usbcp.setup.Setup config "$WORK/config/hotspot.conf" || fail CONFIG_CREATE
java_run "$KIT/provider.jar" kr.ioniq5.usbcp.ApIdentity preflight "$WORK/config/hotspot.conf" "$WORK/config/ap-identity" || fail CONFIG_CHECK
java_run "$KIT/vendor-import.jar" kr.ioniq5.publiccp.VendorAssets "$USB" install || fail VENDOR_INSTALL
echo 'PREPARED' > "$WORK/INSTALL_STATE" && sync || fail RECEIPT
echo 'AP_PREPARATION_COMPLETE'
# Do not delete a partly prepared workspace after a crash or failure: it is
# evidence and is not automatically safe to adopt. No credentials are printed.
