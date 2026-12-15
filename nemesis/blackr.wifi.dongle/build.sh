#!/bin/sh
# build.sh <id> <name> <version> <out.zip>: fills the placeholders and zips the package.
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
ID=$1 NAME=$2 VER=$3 OUT=$4
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
mkdir -p "$W/p"
(cd "$HERE" && cp -R NEMESIS.data svc bin scripts drv "$W/p/")
for f in "$W/p/NEMESIS.data" "$W/p/svc/dongle.sh" "$W/p/bin/diag.sh" "$W/p/scripts/preun.sh"; do
  python3 - "$f" "$ID" "$NAME" "$VER" <<'PY'
import sys
p,i,n,v=sys.argv[1:]
s=open(p,encoding='utf-8').read().replace('__PKG_ID__',i).replace('__PKG_NAME__',n).replace('__PKG_VER__',v)
open(p,'w',encoding='utf-8').write(s)
PY
done
chmod 755 "$W/p/svc/dongle.sh" "$W/p/bin/diag.sh" "$W/p/scripts/preun.sh"
rm -f "$OUT"
(cd "$W/p" && zip -qrX "$OUT" NEMESIS.data svc bin scripts drv)
echo "$OUT"
