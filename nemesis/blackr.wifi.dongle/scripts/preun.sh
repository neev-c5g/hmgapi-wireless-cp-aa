#!/system/bin/sh
# preuninstall: the driver stays loaded until the next reboot (unloading it under a running AP is
# not safe). Our empty /dev/bus/usb guard folders go now; /dev is rebuilt at boot anyway.
export PATH=/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin
ID=__PKG_ID__
G=/dev/.$ID.aoa
if [ -f $G ]; then
  while read -r d; do case "$d" in /dev/bus/usb/*) [ -d "$d" ] && rmdir "$d" 2>/dev/null ;; esac; done < $G
  rm -f $G
fi
# the direct AP's hostapd, dnsmasq and dnsmasq's stdin sleep (pids this package's service wrote)
for f in hostapd.pid dnsmasq.pid dnsin; do
  p=; [ -f /data/local/tmp/$ID/ap/$f ] && read p < /data/local/tmp/$ID/ap/$f 2>/dev/null
  case "$p" in ''|*[!0-9]*) ;; *) kill $p 2>/dev/null ;; esac
done
setprop sys.wifidongle.ap 0 2>/dev/null
setprop sys.wifidongle.ssid '' 2>/dev/null
rm -f /data/misc/wifi/hostapd-dongle.conf
rm -rf /data/local/tmp/$ID
rm -f /data/local/tmp/wifi-ap-parked
echo "Removed. Reboot the head unit to unload the dongle driver."
exit 0
