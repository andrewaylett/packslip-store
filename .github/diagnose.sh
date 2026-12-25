for n in 1 2 3 4 5 6; do
  echo "== round $n $(date +%T)"
  for h in api.github.com github.com example.com objects.githubusercontent.com; do echo "E $h: $(adb shell ping -c1 -W2 $h 2>&1 | head -1)"; done
  sleep 15
done
bash .github/host.sh
adb shell getprop | grep -i dns | sed 's/^/E /'; adb shell dumpsys connectivity | grep -iE "DnsAddresses|LinkProperties" | cut -c1-600 | head -6 | sed 's/^/E /'
exit 0
