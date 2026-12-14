#!/bin/sh
# One-time setup of the VPS (Ubuntu 24.04, 1 vCPU, 1 GB RAM). Run once, as root:
#   ssh root@83.141.102.109 'sh -s' < deploy/setup-server.sh
# Running it twice is safe: every step checks before it changes anything.
set -eu

# 1. Swap. Six small JVMs, Kafka, three PostgreSQL servers and Caddy need about 1.8 GB; 2 GB of swap
#    on top of the 1 GB of RAM holds them, and stops the kernel from killing a service at startup.
if [ ! -f /swapfile ]; then
  fallocate -l 2G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile
  swapon /swapfile
  echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

# 2. Docker and the compose plugin, from Ubuntu's own packages.
apt-get update
DEBIAN_FRONTEND=noninteractive apt-get install -y docker.io docker-compose-v2 ufw
systemctl enable --now docker

# 3. Firewall: SSH, HTTP (Let's Encrypt checks the certificate over it) and HTTPS.
#    PostgreSQL, Kafka, the services and the payment stub publish no port, so nothing else needs opening.
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

# 4. The deploy user: GitHub Actions logs in as it. It may run docker, it has no password and no sudo.
id deploy >/dev/null 2>&1 || useradd --create-home --shell /bin/bash deploy
usermod -aG docker deploy
mkdir -p /opt/tutorly
chown deploy:deploy /opt/tutorly

# 5. The secrets of the stack: one password per database, the JWT key and Grafana's admin password. They are made here and
#    never leave the server. A key that is already in .env is kept, so this also upgrades an old .env.
touch /opt/tutorly/.env
for key in AUTH_DB_PASSWORD CATALOG_DB_PASSWORD BOOKING_DB_PASSWORD JWT_SECRET GRAFANA_PASSWORD; do
  grep -q "^$key=" /opt/tutorly/.env || printf '%s=%s\n' "$key" "$(openssl rand -hex 32)" >> /opt/tutorly/.env
done
chown deploy:deploy /opt/tutorly/.env
chmod 600 /opt/tutorly/.env

# 6. SSH accepts keys only: a leaked password no longer opens the server.
printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin prohibit-password\n' \
  > /etc/ssh/sshd_config.d/00-keys-only.conf
systemctl reload ssh
