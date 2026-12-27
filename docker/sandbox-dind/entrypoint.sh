#!/bin/sh
# Candidate dockerd for API Arena submissions.
#
# - The Docker API listens only on a unix socket shared (by volume) with
#   sandbox-service. There is no TCP listener: candidate code, BuildKit RUN
#   steps and other containers on the Compose network cannot reach the daemon.
# - BuildKit (default bridge) can reach the internet (Maven Central, base images)
#   but not private ranges (the Compose network with postgres/redis/mongo/kafka,
#   the LAN, Tailscale) nor this container.
# - Running candidates (user-defined bridges, br-*) cannot open any connection:
#   not to the internet, not to each other.
#   Inbound traffic from testing-service to published candidate ports is
#   unaffected: replies are ESTABLISHED and leave through the bridge, not eth*.
set -eu

SOCK=/var/run/dind/docker.sock
mkdir -p "$(dirname "$SOCK")"

dockerd-entrypoint.sh dockerd --host="unix://$SOCK" &
DOCKERD=$!
trap 'kill -TERM "$DOCKERD" 2>/dev/null || true' TERM INT

i=0
until docker -H "unix://$SOCK" info >/dev/null 2>&1; do
    i=$((i + 1))
    if [ "$i" -ge 90 ] || ! kill -0 "$DOCKERD" 2>/dev/null; then
        echo "sandbox-dind: dockerd did not come up" >&2
        exit 1
    fi
    sleep 1
done

# The dind entrypoint picks legacy or nft iptables for dockerd: use the same one.
if iptables-legacy -S DOCKER-USER >/dev/null 2>&1; then
    IPT=iptables-legacy
elif iptables-nft -S DOCKER-USER >/dev/null 2>&1; then
    IPT=iptables-nft
else
    echo "sandbox-dind: DOCKER-USER chain not found, refusing to run unfenced" >&2
    kill -TERM "$DOCKERD"
    exit 1
fi

for net in 10.0.0.0/8 172.16.0.0/12 192.168.0.0/16 100.64.0.0/10 169.254.0.0/16; do
    "$IPT" -I DOCKER-USER -o eth+ -d "$net" -m conntrack --ctstate NEW -j DROP
done
"$IPT" -I DOCKER-USER -i br-+ -m conntrack --ctstate NEW -j DROP
for bridge in docker0 br-+; do
    "$IPT" -I INPUT -i "$bridge" -m conntrack --ctstate NEW -j DROP
done
echo "sandbox-dind: API on unix://$SOCK only; builds reach only the internet, candidates nothing ($IPT)"

# wait returns as soon as a signal arrives: keep waiting until dockerd exits.
while kill -0 "$DOCKERD" 2>/dev/null; do
    wait "$DOCKERD" || true
done
