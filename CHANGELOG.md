# Changelog

## CD
- Deploy job: a green push to main builds the image, pushes it to ghcr.io and starts it on the VPS
- VPS stack: PostgreSQL, the app and Caddy (HTTPS via Let's Encrypt, payment stub) in deploy/compose.yaml
- Health check over HTTPS decides whether the deploy is green

## Rating 2
- REST: POST, GET, 201, 400, 404, 409 on lessons, tutors and students; booking and "my lessons"
- Security: login, two roles (STUDENT, TUTOR), 401, 403; confirm is TUTOR only
- Config: dev and prod, health and info; env, heapdump and metrics are 404
- Integration: payment hold before CONFIRMED, 2s timeout, 503 DOWNSTREAM / 422 DOWNSTREAM_REJECTED, correlation id, one log line
- Delivery: Dockerfile, Actions verify, local health 200
- Frozen: bug fixes only until the defense
