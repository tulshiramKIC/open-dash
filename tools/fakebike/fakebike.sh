#!/bin/bash
# Fake bike on the laptop: a Wi-Fi hotspot that looks like the Tripper Dash's access point
# (RE_TEST_000000 / 12345678 at 192.168.1.1) + dash-nav's virtual dash (vdash) on the real
# ports 2000/5000 + the round-cluster viewer. OpenDash runs UNMODIFIED against it.
#
#   fakebike.sh ap-up            create the hotspot (needs sudo; keeps the laptop's own Wi-Fi up)
#   fakebike.sh run [SECONDS]    start the virtual dash + cluster viewer (default 600 s)
#   fakebike.sh press HEX        simulate a joystick button on the dash (e.g. 22)
#   fakebike.sh view             live dash in the browser: http://localhost:8090
#   fakebike.sh ap-down          remove the hotspot
#
# vdash models dash firmware 11.61 (dash-nav, no licence file): it's run from its own checkout,
# never copied into this repo. It can't prove fw 11.63, the real hardware decoder, or riding Wi-Fi.
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
VDASH="${VDASH_DIR:-$HERE/../../../dash-nav/vdash}"
JAVA="${JAVA_BIN:-/home/tulshiram/opt/jdk-17.0.21+9/bin/java}"
WIFI="${WIFI_IF:-wlp4s0}"     # the laptop's normal Wi-Fi interface
AP="fbap0"                     # virtual access-point interface added on top of it
SSID="RE_TEST_000000"
RUNS="$HERE/runs"

case "${1:-}" in
  ap-up)
    # hostapd runs the access point, dnsmasq hands the phone an address. NetworkManager is
    # told to leave the virtual interface alone (it refuses to host an AP on it).
    command -v hostapd >/dev/null || [ -x /usr/sbin/hostapd ] || { echo "needs hostapd:  sudo apt install hostapd"; exit 1; }
    IW=/usr/sbin/iw
    # If the laptop's Wi-Fi is connected, the AP must share its channel (one-channel card).
    # If it isn't (e.g. internet over USB tethering), any channel works: default 6.
    CH=$("$IW" dev "$WIFI" info 2>/dev/null | awk '$1 == "channel" {print $2; exit}')
    CH=${CH:-${AP_CHANNEL:-6}}
    MODE=g; [ "$CH" -gt 14 ] && MODE=a
    echo "hotspot $SSID on channel $CH (802.11$MODE), dash address 192.168.1.1"
    mkdir -p "$RUNS"
    sudo nmcli con delete fakebike >/dev/null 2>&1 || true
    "$IW" dev "$AP" info >/dev/null 2>&1 || sudo "$IW" dev "$WIFI" interface add "$AP" type __ap
    sudo nmcli dev set "$AP" managed no || true
    sudo ip link set "$AP" down 2>/dev/null || true
    sudo "$IW" dev "$AP" set type __ap
    sudo ip addr flush dev "$AP"
    sudo ip addr add 192.168.1.1/24 broadcast 192.168.1.255 dev "$AP"
    sudo ip link set "$AP" up
    cat > "$RUNS/hostapd.conf" <<CONF
interface=$AP
driver=nl80211
ssid=$SSID
hw_mode=$MODE
channel=$CH
wpa=2
wpa_key_mgmt=WPA-PSK
rsn_pairwise=CCMP
wpa_passphrase=12345678
CONF
    sudo pkill -f "hostapd.*$RUNS/hostapd.conf" 2>/dev/null || true
    sudo /usr/sbin/hostapd -B -P "$RUNS/hostapd.pid" "$RUNS/hostapd.conf"
    sudo pkill -f "dnsmasq.*$AP" 2>/dev/null || true
    # Address only — no gateway (option 3) and no DNS (option 6): the phone must never
    # treat the dash Wi-Fi as an internet uplink, or it (and anything tethered) goes offline.
    sudo /usr/sbin/dnsmasq --interface="$AP" --bind-interfaces --except-interface=lo --port=0 \
      --dhcp-range=192.168.1.10,192.168.1.50,12h --dhcp-option=3 --dhcp-option=6 \
      --pid-file="$RUNS/dnsmasq.pid"
    ip -4 -o addr show "$AP"
    ;;
  ap-down)
    sudo pkill -f "hostapd.*$RUNS/hostapd.conf" 2>/dev/null || true
    sudo pkill -f "dnsmasq.*$AP" 2>/dev/null || true
    sudo nmcli con delete fakebike 2>/dev/null || true
    sudo /usr/sbin/iw dev "$AP" del 2>/dev/null || true
    echo "hotspot removed"
    ;;
  run)
    SECS=${2:-600}
    [ -f "$VDASH/build/classes/VDash.class" ] || {
      mkdir -p "$VDASH/build/classes"
      "$(dirname "$JAVA")/javac" --release 11 -d "$VDASH/build/classes" "$VDASH/src/VDash.java"; }
    RUN="$RUNS/$(date +%Y%m%d-%H%M%S)"; mkdir -p "$RUN"; ln -sfn "$RUN" "$RUNS/current"
    pkill -f "[v]dash/cluster.py" 2>/dev/null || true
    python3 "$VDASH/cluster.py" "$RUN" 7000 > "$RUN/cluster.out" 2>&1 &
    for _ in $(seq 1 20); do grep -q listening "$RUN/cluster.out" 2>/dev/null && break; sleep 0.25; done
    echo "run folder: $RUN   (live view: $RUN/live.png, events: $RUN/events.log)"
    echo "virtual dash on :2000 / :5000 as $SSID for ${SECS}s — open OpenDash and tap Connect"
    "$JAVA" -cp "$VDASH/build/classes" VDash --ssid "$SSID" --ctrl 2000 --rtp 5000 \
      --out "$RUN" --mirror 127.0.0.1:7000 --seconds "$SECS"
    ;;
  view)
    # Tiny page that reloads live.png every second; served from the runs folder so it
    # always follows runs/current.
    mkdir -p "$RUNS"
    cat > "$RUNS/index.html" <<'HTML'
<!doctype html><meta charset="utf-8"><title>Live dash</title>
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#111;display:grid;place-items:center;min-height:100vh;font:14px system-ui;color:#888}
img{width:min(92vmin,640px);height:auto}</style>
<img id="d" alt="live dash"><p id="s">waiting for the virtual dash…</p>
<script>
const d=document.getElementById('d'),s=document.getElementById('s');
setInterval(()=>{const i=new Image();i.onload=()=>{d.src=i.src;s.textContent='live · '+new Date().toLocaleTimeString()};
i.src='current/live.png?t='+Date.now()},1000);
</script>
HTML
    echo "live dash: http://localhost:8090"
    exec python3 -m http.server 8090 --bind 127.0.0.1 --directory "$RUNS"
    ;;
  press)
    echo "${2:-22}" > "$RUNS/current/press"
    ;;
  *) sed -n 2,11p "$0" ;;
esac
