"""Patch the running image's nginx config on the prod host: use /data/logs/nginx paths."""
import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)

# 1) build nginx confs locally on 155 into /tmp
script_nginx = r'''
set -e
cat > /tmp/nginx-new.conf <<'EOF'
user  www-data;
worker_processes  auto;
pid /run/nginx.pid;
error_log /data/logs/nginx/error.log warn;

events { worker_connections 1024; }

http {
    include       /etc/nginx/mime.types;
    default_type  application/octet-stream;

    log_format  main  '$remote_addr - $remote_user [$time_local] "$request" '
                      '$status $body_bytes_sent "$http_referer" '
                      '"$http_user_agent" "$http_x_forwarded_for"';

    access_log  /data/logs/nginx/access.log  main;

    sendfile        on;
    keepalive_timeout  65;
    client_max_body_size 100m;

    include /etc/nginx/sites-enabled/*;
}
EOF

cat > /tmp/default-new.conf <<'EOF'
server {
    listen 80;
    server_name _;
    root /var/www/html/public;
    index index.php index.html;

    access_log /data/logs/nginx/access.log;
    error_log  /data/logs/nginx/error.log warn;

    location / {
        try_files $uri $uri/ /index.php?$query_string;
    }

    location ~ \.php$ {
        include fastcgi_params;
        fastcgi_pass unix:/run/php/php8.2-fpm.sock;
        fastcgi_param SCRIPT_FILENAME $document_root$fastcgi_script_name;
        fastcgi_param SCRIPT_NAME     $fastcgi_script_name;
        fastcgi_read_timeout 300s;
    }

    location ~ /\.ht { deny all; }
}
EOF
echo CONF_OK
'''
_, stdout, _ = c.exec_command(script_nginx, timeout=60)
print(stdout.read().decode("utf-8", "replace"))

# 2) push to prod
cmd = (
    "docker cp /tmp/nginx-new.conf jenkins:/tmp/nginx-new.conf && "
    "docker cp /tmp/default-new.conf jenkins:/tmp/default-new.conf && "
    "docker exec jenkins bash -lc '"
    "scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes "
    "/tmp/nginx-new.conf /tmp/default-new.conf deploy@10.0.10.14:/tmp/' && echo PUSHED"
)
_, stdout, _ = c.exec_command(cmd, timeout=180)
print(stdout.read().decode("utf-8", "replace"))
c.close()
