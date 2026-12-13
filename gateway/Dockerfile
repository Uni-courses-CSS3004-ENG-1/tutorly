# The gateway image: Caddy, its Caddyfile, and the built React page. Build it from the gateway folder:
#   docker build -t tutorly-gateway gateway
FROM caddy:2
COPY Caddyfile /etc/caddy/Caddyfile
COPY site /srv
