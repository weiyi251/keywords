#!/bin/bash
# Run as root from a staging directory containing these reviewed deployment files.
set -euo pipefail
umask 022
test "$(id -u)" = 0
test -f app.py && test -f requirements.txt
nginx=/www/server/nginx/sbin/nginx
vhost=/www/server/panel/vhost/nginx/keywords.conf
test -f "$vhost"
"$nginx" -t
sha256sum /www/wwwroot/keywords/current/index.html
install -d -m 0755 /opt/keywords-speech/current /var/lib/keywords-acme/.well-known/acme-challenge
install -d -m 0700 /etc/keywords-speech /var/backups/keywords-speech
if ! id keywords-speech >/dev/null 2>&1; then
    useradd --system --home-dir /var/lib/keywords-speech --shell /sbin/nologin keywords-speech
fi
install -d -o keywords-speech -g keywords-speech -m 0700 /var/lib/keywords-speech
if ! test -x /opt/keywords-speech/venv/bin/python; then
    /usr/bin/python3 -m venv /opt/keywords-speech/venv
fi
/opt/keywords-speech/venv/bin/python -m pip install --disable-pip-version-check -r requirements.txt
install -m 0644 app.py /opt/keywords-speech/current/app.py
install -m 0644 keywords-speech.service /etc/systemd/system/keywords-speech.service
if ! test -f /etc/keywords-speech/service.env; then
    /opt/keywords-speech/venv/bin/python initialize_config.py
fi
systemctl daemon-reload
systemctl enable --now keywords-speech.service
curl --fail --silent --retry 5 --retry-connrefused --retry-delay 1 http://127.0.0.1:18761/health
if ! grep -q 'root /var/lib/keywords-acme;' "$vhost"; then
    backup="/var/backups/keywords-speech/keywords.$(date +%Y%m%d%H%M%S).conf"
    cp -a "$vhost" "$backup"
    # 原部署用服务器 IP 作 server_name；这里按「该 vhost 里第一个 server_name 行」定位，
    # 不写死具体地址（地址已从仓库清除）。0 地址表示只处理第一处匹配。
    sed -i '0,/server_name /s//&\n    location ^~ \/.well-known\/acme-challenge\/ { root \/var\/lib\/keywords-acme; default_type text\/plain; try_files $uri =404; }/' "$vhost"
    if ! "$nginx" -t; then
        cp -a "$backup" "$vhost"
        exit 1
    fi
    "$nginx" -s reload
fi
if ! test -x /opt/keywords-certbot/bin/certbot; then
    /usr/bin/python3 -m venv /opt/keywords-certbot
fi
/opt/keywords-certbot/bin/python -m pip install --disable-pip-version-check 'certbot>=5.4,<6'
/opt/keywords-certbot/bin/certbot --version
sha256sum /www/wwwroot/keywords/current/index.html
