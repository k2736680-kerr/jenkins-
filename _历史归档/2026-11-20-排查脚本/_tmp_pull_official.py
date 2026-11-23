import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
_, stdout, _ = c.exec_command(
    "echo '=== 官方 php:8.2-fpm 是否已有 ==='; "
    "docker images | grep -E 'php.*8\\.2-fpm' | head -5 || echo NONE; "
    "echo '=== 拉一下看大小 ==='; "
    "timeout 180 docker pull --platform linux/arm64 php:8.2-fpm 2>&1 | tail -4",
    timeout=240)
print(stdout.read().decode("utf-8", "replace"))
c.close()
