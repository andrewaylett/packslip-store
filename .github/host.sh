echo "H hosts:"; sed 's/^/H   /' /etc/hosts
echo "H resolv:"; grep -v '^#' /etc/resolv.conf | sed 's/^/H   /'; resolvectl status 2>/dev/null | sed 's/^/H   /'
for h in api.github.com github.com example.com; do echo "H getent $h: $(getent ahosts $h | awk '{print $1}' | sort -u | tr '\n' ' ')"; done
for h in api.github.com github.com; do echo "H dig $h: $(dig +short $h | tr '\n' ' ') AAAA: $(dig +short AAAA $h | tr '\n' ' ')"; done
