#!/bin/bash
set -euo pipefail
test "$(id -u)" = 0
test -s /etc/letsencrypt/live/keywords-ip/fullchain.pem
target=/www/server/panel/vhost/nginx/keywords-speech-https.conf
test ! -e "$target" # No unreviewed replacement of an existing TLS vhost.
install -m 0644 keywords-speech-https.conf "$target"
if ! /www/server/nginx/sbin/nginx -t; then
    mv "$target" /var/backups/keywords-speech/rejected-https.conf
    exit 1
fi
/www/server/nginx/sbin/nginx -s reload
install -m 0755 keywords-reload-tls /usr/local/sbin/keywords-reload-tls
install -m 0644 keywords-certbot-renew.service keywords-certbot-renew.timer /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now keywords-certbot-renew.timer
/opt/keywords-certbot/bin/certbot renew --dry-run --cert-name keywords-ip --run-deploy-hooks --deploy-hook /usr/local/sbin/keywords-reload-tls
systemctl list-timers keywords-certbot-renew.timer --no-pager
