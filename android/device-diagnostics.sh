#!/data/data/com.termux/files/usr/bin/sh
# Run in Termux on the physical device; no root, network, or identifiers.
set -eu
for key in ro.product.model ro.product.cpu.abilist ro.build.version.sdk ro.soc.model; do
  printf '%s: ' "$key"
  getprop "$key"
done
grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo
df -h /data
if command -v adb >/dev/null 2>&1; then
  echo 'Optional: pair wireless debugging manually; no automatic connection.'
fi
echo 'Thermal status requires Android PowerManager or explicitly paired ADB.'
