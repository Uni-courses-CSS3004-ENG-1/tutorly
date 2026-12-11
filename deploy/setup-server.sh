#!/bin/sh
# One-time setup of the VPS (Ubuntu 24.04, 1 vCPU, 1 GB RAM). Run once, as root:
#   ssh root@83.141.102.109 'sh -s' < deploy/setup-server.sh
# Running it twice is safe: every step checks before it changes anything.
set -eu

# 1. Swap. Java + PostgreSQL + Caddy just fit in 1 GB; 2 GB of swap stops the kernel
#    from killing the app when memory peaks during startup.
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
#    PostgreSQL and the payment stub publish no port, so nothing else needs opening.
ufw allow 22/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw --force enable

# 4. The deploy user: GitHub Actions logs in as it. It may run docker, it has no password and no sudo.
id deploy >/dev/null 2>&1 || useradd --create-home --shell /bin/bash deploy
usermod -aG docker deploy
mkdir -p /opt/tutorly
chown deploy:deploy /opt/tutorly

# 5. The two secrets of the stack. They are made here and never leave the server.
if [ ! -f /opt/tutorly/.env ]; then
  printf 'DB_PASSWORD=%s\nJWT_SECRET=%s\n' "$(openssl rand -hex 24)" "$(openssl rand -hex 32)" > /opt/tutorly/.env
  chown deploy:deploy /opt/tutorly/.env
  chmod 600 /opt/tutorly/.env
fi

# 6. SSH accepts keys only: a leaked password no longer opens the server.
printf 'PasswordAuthentication no\nKbdInteractiveAuthentication no\nPermitRootLogin prohibit-password\n' \
  > /etc/ssh/sshd_config.d/00-keys-only.conf
systemctl reload ssh
