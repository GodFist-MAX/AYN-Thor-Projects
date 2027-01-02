# Real servers for the network tests. Everything in here is made up, the passwords as well.
FROM ubuntu:24.04
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      samba samba-vfs-modules vsftpd openssh-server putty-tools apache2 apache2-utils nginx-core libnginx-mod-http-dav-ext \
      rclone openssl ca-certificates iproute2 procps libsodium23 libmemcached11t64 libmemcachedutil2t64 libldap2 libpq5 libmysqlclient21 \
      libhiredis1.1.0 libncurses6 libpcre2-posix3 \
 && mkdir /deb && cd /deb \
 && apt-get download proftpd-core proftpd-mod-crypto pure-ftpd pure-ftpd-common \
 && for d in proftpd*.deb; do dpkg -x "$d" /opt/proftpd; done \
 && for d in pure*.deb; do dpkg -x "$d" /opt/pureftpd; done \
 && rm -rf /deb /var/lib/apt/lists/*
COPY start.sh /start.sh
CMD ["/bin/bash", "/start.sh"]
