#!/data/data/com.termux/files/usr/bin/bash
# Starts a Grok Build device sign-in that outlives the ssh session; the link lands in ~/grok-login.log.
pkill -f "[g]rok login --device-auth" 2>/dev/null && sleep 1
rm -f ~/grok-login.log
nohup setsid proot-distro login debian -- /root/.grok/bin/grok login --device-auth > ~/grok-login.log 2>&1 < /dev/null &
for _ in $(seq 30); do
  grep -q "loginDeepControl" ~/grok-login.log 2>/dev/null && break
  sleep 1
done
echo "sign-in processes: $(pgrep -f "[g]rok login --device-auth" | wc -l)"
grep -q "loginDeepControl" ~/grok-login.log && echo "link ready" || { echo "no link yet:"; cat ~/grok-login.log; }
