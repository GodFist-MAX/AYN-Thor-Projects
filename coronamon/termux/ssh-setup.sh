#!/data/data/com.termux/files/usr/bin/bash
# Lets the Mac reach this Termux over USB: `adb forward tcp:8022 tcp:8022`, then
# `ssh -i ~/.ssh/thor_termux -p 8022 localhost`. Only the Mac's key works, and sshd listens on
# 127.0.0.1 only, so nothing on Wi-Fi can reach it. Stop it with `pkill sshd`.
set -eu
command -v sshd >/dev/null || { { yes || true; } | pkg install -y openssh; }
mkdir -p ~/.ssh
chmod 700 ~/.ssh
touch ~/.ssh/authorized_keys
chmod 600 ~/.ssh/authorized_keys
key=$(cat /sdcard/Download/thor_termux.pub)
grep -qF "$key" ~/.ssh/authorized_keys || echo "$key" >> ~/.ssh/authorized_keys
pkill -x sshd 2>/dev/null || true
sshd -o ListenAddress=127.0.0.1 -o PasswordAuthentication=no -o KbdInteractiveAuthentication=no
echo "sshd is listening on 127.0.0.1:8022 for the Mac's key"
