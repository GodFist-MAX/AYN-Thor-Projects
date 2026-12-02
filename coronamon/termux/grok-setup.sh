#!/data/data/com.termux/files/usr/bin/bash
# Grok Build on the AYN Thor. Run it inside Termux:  bash /sdcard/Download/grok-setup.sh
#
# Grok Build's Linux build expects /etc/resolv.conf and CA certificates, which Android doesn't have,
# so it runs inside a Debian userland (proot-distro). This adds a `grok` command to Termux, lets
# Coronamon ask Termux to run it (allow-external-apps), and signs in through cursor.com. It follows
# the Mac's release channel (unified), the one that lists the Claude models, not the public stable one.
# Safe to run again: finished steps are skipped.
set -eu

step() { printf '\n\033[1;33m== %s\033[0m\n' "$*"; }

termux-wake-lock 2>/dev/null || true
trap 'termux-wake-unlock 2>/dev/null || true' EXIT

step "1/5  Termux settings"
mkdir -p ~/.termux
touch ~/.termux/termux.properties
for prop in allow-external-apps terminal-onclick-url-open; do
  if ! grep -Eq "^[[:space:]]*$prop[[:space:]]*=[[:space:]]*true" ~/.termux/termux.properties; then
    echo "$prop = true" >> ~/.termux/termux.properties
  fi
done
termux-reload-settings 2>/dev/null || true

step "2/5  Installing proot-distro"
if ! command -v proot-distro >/dev/null; then
  { yes || true; } | pkg install -y proot-distro
fi

step "3/5  Installing Debian (one time, about 30 MB)"
proot-distro login debian -- true 2>/dev/null || proot-distro install debian

step "4/5  Installing Grok Build (one time, about 500 MB)"
proot-distro login debian -- bash -c '
  set -e
  if [ ! -x /root/.grok/bin/grok ]; then
    export DEBIAN_FRONTEND=noninteractive
    apt-get update -qq
    apt-get install -y -qq curl ca-certificates >/dev/null
    curl -fsSL https://x.ai/cli/install.sh -o /tmp/grok-install.sh
    bash /tmp/grok-install.sh
  fi
  c=/root/.grok/config.toml
  touch "$c"
  if ! grep -q "^\[cli\.channels\.unified\]" "$c"; then
    printf "\n[cli.channels.unified]\nbinary = \"agent-host\"\n\n[[cli.channels.unified.sources]]\nurl = \"https://x.ai/cli/unified\"\nauth = \"anonymous\"\n" >> "$c"
  fi
  if ! grep -q "^channel = \"unified\"" "$c"; then
    sed -i "/^channel *=/d" "$c"
    if grep -q "^\[cli\]" "$c"; then
      sed -i "/^\[cli\]/a channel = \"unified\"" "$c"
    else
      printf "\n[cli]\nchannel = \"unified\"\n" >> "$c"
    fi
  fi
  /root/.grok/bin/grok --version | grep -q "\[unified\]" || /root/.grok/bin/grok update
'

step "5/5  Adding the grok command"
cat > "$PREFIX/bin/grok" <<'EOF'
#!/data/data/com.termux/files/usr/bin/bash
exec proot-distro login debian --shared-tmp -- /root/.grok/bin/grok "$@"
EOF
chmod 755 "$PREFIX/bin/grok"
# In Termux, plain `grok` can be another install (a ~/.bashrc function or ~/.grok/bin), so use this one by path
grok="$PREFIX/bin/grok"
"$grok" --version

printf '\n\033[1;32mGrok Build is installed.\033[0m\n'
if proot-distro login debian -- test -s /root/.grok/auth.json; then
  printf 'Already signed in.\n'
else
  printf 'Sign in with the same account you use for Grok Build on your Mac.\n'
  printf 'Chrome opens the cursor.com page: tap "Continue to sign in" and finish there.\n'
  printf 'If your company sign-in asks to set up Okta Verify here, open the same link on your Mac instead.\n\n'
  log="${TMPDIR:-$PREFIX/tmp}/grok-login.log"
  "$grok" login --device-auth > "$log" 2>&1 &
  pid=$!
  url=
  for _ in $(seq 60); do
    url=$(grep -o 'https://[^[:space:]]*' "$log" 2>/dev/null | head -1)
    [ -n "$url" ] || ! kill -0 "$pid" 2>/dev/null && break
    sleep 1
  done
  cat "$log"
  # Opera, the default browser here, stalls on "Loading..." for this page
  if [ -n "$url" ]; then
    am start -a android.intent.action.VIEW -d "$url" -p com.android.chrome >/dev/null 2>&1 \
      || termux-open-url "$url" 2>/dev/null || true
  fi
  if ! wait "$pid"; then
    printf '\nThe sign-in did not finish. Run this script again to retry.\n'
    exit 1
  fi
  sed -n '/Waiting for the sign-in/,$p' "$log" | tail -n +2
fi

printf '\nClaude models on this account:\n'
"$grok" models 2>/dev/null | grep -i claude || printf 'none listed - tell Grok on your Mac\n'
