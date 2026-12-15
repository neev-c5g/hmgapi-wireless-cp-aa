#!/system/bin/sh
# Launch (NEMESIS app): a fresh Wi-Fi snapshot, then the service log and diagnostics copied to the
# USB stick (folder __PKG_ID__-logs), when one is in.
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
ID=__PKG_ID__
ST=/data/local/tmp/$ID
LOGS=/data/nemesis/logs/$ID
mkdir -p $ST
F=$ST/wifi-now.txt
{ echo "== $(date)"
  grep -e "^88x2bu " -e "^bcmdhd " /proc/modules
  ls /sys/class/net
  echo "wlan.driver.status=$(getprop wlan.driver.status)"
  ps | grep -e hostapd -e wpa_supplicant -e dnsmasq
  echo "== logcat"
  logcat -d -v time -s WifiHW:* WifiStateMachine:* WifiService:* SoftapController:* NetworkManagementService:* WifiMonitor:* hostapd:* netd:* TetherController:*
} > $F 2>&1
OUT=
for u in /storage/usb0 /storage/usb1 /storage/usb2; do
  [ -d $u ] && mkdir -p $u/$ID-logs 2>/dev/null && OUT=$u/$ID-logs && break
done
if [ -z "$OUT" ]; then echo "No USB stick: logs are in $ST and $LOGS"; exit 0; fi
for f in $F $ST/wifi-diag.txt $LOGS/*.log; do [ -f $f ] && cat $f > $OUT/${f##*/}; done
sync
echo "Copied to $OUT"
