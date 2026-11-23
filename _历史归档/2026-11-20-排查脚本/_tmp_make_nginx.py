import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")

nginx_conf = """user  www-data;
worker_processes  auto;
pid /run/nginx.pid;
error_log /data/logs/nginx/error.log warn;

events {
    worker_connections  1024;
}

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
"""

default_conf = """server {
    listen 80;
    server_name _;
    root /var/www/html/public;
    index index.php index.html;

    access_log /data/logs/nginx/access.log;
    error_log  /data/logs/nginx/error.log warn;

    location / {
        try_files $uri $uri/ /index.php?$query_string;
    }

    location ~ \\.php$ {
        include fastcgi_params;
        fastcgi_pass unix:/run/php/php8.2-fpm.sock;
        fastcgi_param SCRIPT_FILENAME $document_root$fastcgi_script_name;
        fastcgi_param SCRIPT_NAME     $fastcgi_script_name;
        fastcgi_read_timeout 300s;
    }

    location ~ /\\.ht {
        deny all;
    }
}
"""

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/nginx-new.conf", "w") as f:
    f.write(nginx_conf)
with sftp.file("/tmp/default-new.conf", "w") as f:
    f.write(default_conf)
sftp.close()
print("written")
c.close()
