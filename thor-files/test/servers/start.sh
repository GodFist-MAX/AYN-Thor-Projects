#!/bin/bash
# Starts all servers inside the container. Every server shows the same folder, /data.
set -eu
PASS='Blue kite 7ü#'
# A second account with the same files, for tries by hand: adb can't type an ü.
ANNA='paper-boat-12'
HOST="${SERVER_NAME:-localhost}"

useradd -u 1500 -d /data -s /bin/bash tester 2>/dev/null || true
useradd -o -u 1500 -d /data -s /bin/bash anna 2>/dev/null || true
printf '%s\n' "tester:$PASS" "anna:$ANNA" | chpasswd
mkdir -p /data /data2 /run/sshd /run/vsftpd/empty /var/run/samba /etc/certs
# The files that the tests expect. The big one takes no space on the disk.
cd /data
mkdir -p "A folder with spaces/inner" '[brackets] {x} *'
echo inner > "A folder with spaces/ä é ñ 😀 日本.txt"
echo in > '[brackets] {x} */in.txt'
echo hidden > ".hidden file"
echo old > old.txt && touch -d '2020-03-04 05:06:07Z' old.txt
printf x > "$(printf 'latin-\344.txt')"
head -c 3000000 /dev/urandom > random.bin
truncate -s 5368709117 big.bin && printf END >> big.bin
ln -sfn "A folder with spaces" "link to folder"
ln -sf random.bin "link to file"
ln -sf nowhere "broken link"
# nginx refuses to list a folder with a broken link in it.
rm -rf /data3 && cp -al /data /data3 && rm "/data3/broken link"
chown -hR tester:tester /data /data2 /data3
chmod 755 /data

cd /etc/certs
if [ ! -f server.pem ]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 3650 -keyout server.key -out server.crt \
    -subj "/CN=$HOST" -addext "subjectAltName=DNS:$HOST,IP:127.0.0.1" 2>/dev/null
  cat server.key server.crt > server.pem
  chmod 600 server.key server.pem
fi

# --- FTP: vsftpd on 2121 (plain), 2122 (TLS), 2123 (TLS from the start), 2124 and 2125 (only two connections, only one)
vsftpd_conf() {
  cat > "/etc/vsftpd-$1.conf" <<CONF
listen=YES
listen_port=$1
background=YES
anonymous_enable=NO
local_enable=YES
write_enable=YES
local_umask=022
chroot_local_user=YES
allow_writeable_chroot=YES
secure_chroot_dir=/run/vsftpd/empty
pam_service_name=vsftpd
pasv_min_port=$2
pasv_max_port=$3
seccomp_sandbox=NO
max_per_ip=${5:-0}
$4
CONF
  vsftpd "/etc/vsftpd-$1.conf" &
}
TLS=$(printf 'ssl_enable=YES\nrsa_cert_file=/etc/certs/server.pem\nrequire_ssl_reuse=YES\nforce_local_logins_ssl=YES\nforce_local_data_ssl=YES\nssl_ciphers=HIGH')
vsftpd_conf 2121 30000 30019 ""
vsftpd_conf 2122 30020 30039 "$TLS"
vsftpd_conf 2123 30040 30059 "$TLS
implicit_ssl=YES"
vsftpd_conf 2124 30142 30150 "" 2
vsftpd_conf 2125 30151 30159 "" 1

# --- FTP: ProFTPD on 2131 (plain), 2132 (TLS), 2133 (only TLS 1.3), 2135 (the same with two connections at most)
/opt/proftpd/usr/sbin/ftpasswd --help >/dev/null 2>&1 || true
HASH=$(openssl passwd -6 "$PASS")
HASH2=$(openssl passwd -6 "$ANNA")
printf '%s:1500:1500::/data:/bin/bash\n' "tester:$HASH" "anna:$HASH2" > /etc/ftp.passwd
chmod 600 /etc/ftp.passwd
proftpd_conf() {
  cat > "/etc/proftpd-$1.conf" <<CONF
ModulePath /opt/proftpd/usr/lib/proftpd
LoadModule mod_tls.c
ServerType standalone
ServerName test
Port $1
UseIPv6 off
User nobody
Group nogroup
PidFile /run/proftpd-$1.pid
ScoreboardFile /run/proftpd-$1.score
DelayTable none
WtmpLog off
TransferLog none
AuthUserFile /etc/ftp.passwd
AuthOrder mod_auth_file.c
RequireValidShell off
DefaultRoot /data
PassivePorts $2 $3
AllowOverwrite on
AllowStoreRestart on
Umask 022
$4
CONF
  /opt/proftpd/usr/sbin/proftpd -c "/etc/proftpd-$1.conf" &
}
PTLS='TLSEngine on
TLSRequired on
TLSRSACertificateFile /etc/certs/server.crt
TLSRSACertificateKeyFile /etc/certs/server.key
TLSLog none'
proftpd_conf 2131 30060 30079 ""
proftpd_conf 2132 30080 30099 "$PTLS
TLSProtocol TLSv1.2 TLSv1.3"
proftpd_conf 2133 30100 30119 "$PTLS
TLSProtocol TLSv1.3"
proftpd_conf 2135 30160 30169 "$PTLS
TLSProtocol TLSv1.3
MaxClientsPerUser 2"

# --- FTP: Pure-FTPd on 2141 (TLS possible)
mkdir -p /etc/pure-ftpd
# Its own tool makes hashes that take seconds for each login.
printf '%s:1500:1500::/data/./::::::::::::\n' "tester:$HASH" "anna:$HASH2" > /etc/pure-ftpd/passwd
/opt/pureftpd/usr/bin/pure-pw mkdb /etc/pure-ftpd/pureftpd.pdb -f /etc/pure-ftpd/passwd
/opt/pureftpd/usr/sbin/pure-ftpd -S 2141 -l puredb:/etc/pure-ftpd/pureftpd.pdb -p 30120:30139 -E -A -c 50 -C 50 \
  -Y 1 -2 /etc/certs/server.pem &

# --- SSH on 2222 (password and key), 2223 (only as an answer to a question, other key, changes its keys all the time)
#     and 2224 (only with a key, and its own one is RSA). The tests fetch their keys from /data2/keys.
ssh-keygen -A >/dev/null
mkdir -p /data2/keys
cd /data2/keys
if [ ! -f authorized_keys ]; then
  ssh-keygen -q -t ed25519 -N '' -C '' -f ed25519
  ssh-keygen -q -t ed25519 -N 'green tea' -C '' -f ed25519-password
  ssh-keygen -q -t rsa -b 3072 -m PEM -N '' -C '' -f rsa-pem
  ssh-keygen -q -t rsa -b 2048 -N 'green tea' -C '' -f rsa-password
  ssh-keygen -q -t ecdsa -b 256 -N '' -C '' -f ecdsa
  ssh-keygen -q -t ed25519 -N '' -C '' -f stranger
  echo 'green tea' > /tmp/word
  puttygen ed25519 -O private -o putty.ppk --new-passphrase /tmp/word
  cat ed25519.pub ed25519-password.pub rsa-pem.pub rsa-password.pub ecdsa.pub > authorized_keys
  ssh-keygen -q -t ed25519 -N '' -f /etc/ssh/other_key
fi
chown -R tester:tester /data2/keys
ssh_conf() {
  cat > "/etc/ssh/sshd_test_$1" <<CONF
Port $1
UsePAM yes
AuthorizedKeysFile /data2/keys/authorized_keys
StrictModes no
MaxStartups 100
PidFile /run/sshd-$1.pid
$2
CONF
  /usr/sbin/sshd -f "/etc/ssh/sshd_test_$1"
}
ssh_conf 2222 "PasswordAuthentication yes
KbdInteractiveAuthentication no
Subsystem sftp internal-sftp"
ssh_conf 2223 "PasswordAuthentication no
KbdInteractiveAuthentication yes
PubkeyAuthentication no
HostKey /etc/ssh/other_key
RekeyLimit 3M
Subsystem sftp /usr/lib/openssh/sftp-server"
ssh_conf 2224 "PasswordAuthentication no
KbdInteractiveAuthentication no
HostKey /etc/ssh/ssh_host_rsa_key
Subsystem sftp internal-sftp"

# --- SFTP without OpenSSH: ProFTPD on 2134, rclone on 2225
cp /etc/ssh/ssh_host_ed25519_key /etc/ssh/ssh_host_rsa_key /etc/certs/ && chmod 600 /etc/certs/ssh_host_*
proftpd_conf 2134 30140 30141 "LoadModule mod_sftp.c
SFTPEngine on
SFTPHostKey /etc/certs/ssh_host_rsa_key
SFTPHostKey /etc/certs/ssh_host_ed25519_key
SFTPAuthMethods password"
su tester -c "HOME=/tmp rclone serve sftp /data --addr :2225 --user tester --pass '$PASS' --log-file /tmp/rclone-sftp.log" &

# --- SMB on 4445 (encryption possible), 4446 (encryption required), 4447 (only SMB 1), 4448 (only SMB 2, which can't
# encrypt) and 4449 (SMB 3.0.2, whose cipher is another one than that of 3.1.1)
# Samba takes one of two accounts with the same number for the other and then refuses to write, so anna has one of her own here.
useradd -u 1501 -g tester -M -s /usr/sbin/nologin smb-anna 2>/dev/null || true
echo 'smb-anna = anna' > /etc/samba/users
chmod g+w /data
smb_conf() { # port, line about encryption, oldest and newest version
  mkdir -p "/var/lib/samba-$1/private" "/run/samba-$1" "/var/cache/samba-$1"
  cat > "/etc/samba/smb-$1.conf" <<CONF
[global]
  workgroup = WORKGROUP
  server role = standalone server
  smb ports = $1
  disable netbios = yes
  username map = /etc/samba/users
  force create mode = 0664
  force directory mode = 0775
  map to guest = bad user
  guest account = tester
  private dir = /var/lib/samba-$1/private
  state directory = /var/lib/samba-$1
  lock directory = /run/samba-$1
  pid directory = /run/samba-$1
  cache directory = /var/cache/samba-$1
  ncalrpc dir = /run/samba-$1/ncalrpc
  log file = /var/log/samba/log-$1.%m
  load printers = no
  printing = bsd
  printcap name = /dev/null
  server min protocol = $3
  server max protocol = $4
  $2
[Files]
  path = /data
  read only = no
  valid users = tester smb-anna
[Photos of Ä & B]
  comment = A second share
  path = /data2
  read only = no
  valid users = tester smb-anna
[Read only]
  path = /data
  read only = yes
  valid users = tester smb-anna
[Open]
  path = /data2
  read only = yes
  guest ok = yes
[Hidden\$]
  path = /data2
  valid users = tester smb-anna
CONF
  printf '%s\n%s\n' "$PASS" "$PASS" | smbpasswd -c "/etc/samba/smb-$1.conf" -s -a tester >/dev/null
  printf '%s\n%s\n' "$ANNA" "$ANNA" | smbpasswd -c "/etc/samba/smb-$1.conf" -s -a smb-anna >/dev/null
  smbd -D -s "/etc/samba/smb-$1.conf"
}
smb_conf 4445 "server smb encrypt = desired" SMB2_02 SMB3_11
smb_conf 4446 "server smb encrypt = required" SMB3_00 SMB3_11
smb_conf 4447 "" NT1 NT1
smb_conf 4448 "" SMB2_02 SMB2_10
smb_conf 4449 "server smb encrypt = desired" SMB2_02 SMB3_02

# --- WebDAV: Apache on 8081 (Basic), 8444 (Basic, TLS), and /digest/ on both
htpasswd -bc /etc/apache2/users "tester" "$PASS" 2>/dev/null
htpasswd -b /etc/apache2/users "anna" "$ANNA" 2>/dev/null
printf 'tester:Files:%s\n' "$(printf 'tester:Files:%s' "$PASS" | md5sum | cut -d' ' -f1)" > /etc/apache2/digest
chmod 644 /etc/apache2/users /etc/apache2/digest
a2enmod -q dav dav_fs auth_digest ssl alias >/dev/null
echo 'export APACHE_RUN_USER=tester APACHE_RUN_GROUP=tester' >> /etc/apache2/envvars
printf 'Listen 8081\nListen 8444\n' > /etc/apache2/ports.conf
rm -f /etc/apache2/sites-enabled/*
DAV='Alias /dav/ /data/
  Alias /digest/ /data/
  <Location /dav/>
    DAV On
    AuthType Basic
    AuthName "Files"
    AuthUserFile /etc/apache2/users
    Require valid-user
  </Location>
  <Location /digest/>
    DAV On
    AuthType Digest
    AuthName "Files"
    AuthUserFile /etc/apache2/digest
    Require valid-user
  </Location>
  Redirect /moved/ /dav/
  <Directory /data>
    Options Indexes FollowSymLinks
    Require all granted
  </Directory>
  DavMinTimeout 60
  LimitXMLRequestBody 0
  # Newer versions stop at 1 GB by themselves.
  LimitRequestBody 0'
cat > /etc/apache2/sites-enabled/dav.conf <<CONF
ServerName $HOST
DavLockDB /var/lock/apache2/DavLock
<VirtualHost *:8081>
  $DAV
</VirtualHost>
<VirtualHost *:8444>
  SSLEngine on
  SSLCertificateFile /etc/certs/server.crt
  SSLCertificateKeyFile /etc/certs/server.key
  $DAV
</VirtualHost>
CONF
mkdir -p /var/lock/apache2 /var/run/apache2
chown tester /var/lock/apache2
apachectl start

# --- WebDAV: nginx on 8082
cat > /etc/nginx/test.conf <<CONF
load_module modules/ngx_http_dav_ext_module.so;
user tester;
worker_processes 2;
pid /run/nginx-test.pid;
error_log /var/log/nginx/test.log;
events {}
http {
  access_log off;
  dav_ext_lock_zone zone=foo:10m;
  client_max_body_size 0;
  client_body_temp_path /data2/.nginx;
  server {
    listen 8082;
    location / {
      root /data3;
      dav_methods PUT DELETE MKCOL COPY MOVE;
      dav_ext_methods PROPFIND OPTIONS LOCK UNLOCK;
      dav_ext_lock zone=foo;
      create_full_put_path off;
      auth_basic "Files";
      auth_basic_user_file /etc/apache2/users;
    }
  }
}
CONF
nginx -c /etc/nginx/test.conf

# --- WebDAV: rclone on 8083
su tester -c "HOME=/tmp rclone serve webdav /data --addr :8083 --user tester --pass '$PASS' --links=false --log-file /tmp/rclone.log" &

sleep 1
echo "ready"
exec tail -f /dev/null
