import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
_, stdout, _ = c.exec_command(
    "pkill -f 'docker build.*arm64' && echo KILLED || echo NO_PROC; sleep 2; "
    "echo '=== grpc 镜像结构 ==='; "
    "IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-grpc; "
    "docker run --rm --entrypoint bash $IMG -lc '"
    "php -v | head -1; "
    "echo \"--- fpm pool ---\"; ls /etc/php/8.2/fpm/pool.d/ 2>/dev/null; "
    "echo \"--- fpm bin ---\"; command -v php-fpm8.2 || command -v php-fpm || echo NO_FPM; "
    "echo \"--- nginx ---\"; command -v nginx || echo NO_NGINX; "
    "echo \"--- 扩展 ---\"; php -m | grep -E \"^(grpc|redis|imagick|zip|intl|gd)$\" | tr \"\\n\" \" \"' 2>&1 | tail -18",
    timeout=180)
print(stdout.read().decode("utf-8", "replace"))
c.close()
