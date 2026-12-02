#!/data/data/com.termux/files/usr/bin/bash
# Sets up Grok Build in Termux's Debian like the Mac's: unified channel, Claude Opus 5.5 (1M context) at max effort,
# always-approve; and points Termux's grok command at it. Rerun it any time; it rewrites both blocks.
set -e
rootfs=$PREFIX/var/lib/proot-distro/containers/debian/rootfs
cfg=$rootfs/root/.grok/config.toml
mkdir -p "$rootfs/root/coronamon"
cat > "$cfg.new" <<'EOF'
[cli]
installer = "internal"
channel = "unified"
auto_update = true

[cli.channels.unified]
binary = "agent-host"

[[cli.channels.unified.sources]]
url = "https://x.ai/cli/unified"
auth = "anonymous"

[ui]
permission_mode = "always-approve"

[models]
default = "claude-opus-5-5[fast=false,context=1m]"
default_reasoning_effort = "max"

# Nothing running in Grok Build here reads its sign-in or the ssh keys, whoever asks (Coronamon's Claude brain too).
[permission]
deny = [
  "Read(/root/.grok/auth.json*)",
  "Edit(/root/.grok/auth.json*)",
  "Grep(/root/.grok/**)",
  "Bash(*auth.json*)",
  "Read(/data/data/com.termux/files/home/.ssh/**)",
  "Bash(*/.ssh/*)",
  "Read(/data/data/com.termux/files/home/.config/grok-thor/**)",
  "Bash(*xai_key*)",
]
EOF
mv -f "$cfg.new" "$cfg"

rc=$HOME/.bashrc
tmp=$(mktemp)
awk '/^# >>> grok on the thor >>>/{skip=1} !skip{print} /^# <<< grok on the thor <<</{skip=0}' "$rc" > "$tmp"
cat >> "$tmp" <<'EOF'
# >>> grok on the thor >>>
# grok is Grok Build in Termux's Debian once it's signed in (grok-signin); until then it's the Mac's Grok Build over the
# USB cable (grok-mac), which is signed in there. Functions win over PATH, so these survive the Grok installer's block.
grok() {
  if [ -s "$PREFIX/var/lib/proot-distro/containers/debian/rootfs/root/.grok/auth.json" ]; then "$PREFIX/bin/grok" "$@"
  else "$HOME/.local/bin/grok-mac"; fi
}
agent() { "$PREFIX/bin/grok" "$@"; }
# The older build that signs in with the xAI API key (no Claude models).
grok-xai() { "$HOME/.local/bin/grok-thor" "$@"; }
export PATH="$HOME/.local/bin:$PATH"
# <<< grok on the thor <<<
EOF
cat "$tmp" > "$rc"
rm -f "$tmp"
echo "config and bashrc updated"
