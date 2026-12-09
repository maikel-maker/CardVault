#!/bin/bash
# Lance CardVault sur un téléphone virtuel : captures d'écran, puis autotest des 3 sources de prix sur les vrais sites.
set -x
PKG=be.maikel.cardvault
mkdir -p out
adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk || { echo "INSTALL_FAILED" > out/result.txt; exit 1; }
adb logcat -c

shot() { sleep "$2"; adb exec-out screencap -p > "out/$1.png"; }
go() { adb shell am start -S -W -n $PKG/.MainActivity "$@"; }

go --es demo 1;                      shot 01-collection 6
go --es demo 1 --es screen add;      shot 02-ajouter 4
go --es demo 1 --es screen detail;   shot 03-fiche 4
go;                                  shot 04-vide 4

# Autotest réel : recherche PriceCharting, fiche, eBay vendus, Cardmarket
go --es selftest 1 --es screen diag
for i in $(seq 1 60); do
  sleep 10
  if adb logcat -d -s CardVault | grep -q "SELFTEST fin"; then break; fi
done
shot 05-sources 2
adb shell input swipe 500 1800 500 400 300; shot 06-journal 1

adb logcat -d -s CardVault > out/console.txt
grep -E "SELFTEST|PROBE" out/console.txt > out/selftest.txt
adb logcat -d -b crash > out/crash.txt
if grep -q "FATAL EXCEPTION" out/crash.txt; then echo "CRASH" > out/result.txt; cat out/crash.txt; exit 1; fi
echo "OK" > out/result.txt
cat out/selftest.txt
