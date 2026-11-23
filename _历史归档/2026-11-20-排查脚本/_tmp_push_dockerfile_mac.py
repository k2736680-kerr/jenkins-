import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.33.68", username="admin", password="5555", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
# 建目录
c.exec_command("mkdir -p /Users/admin/php-runtime")[1].read()
sftp.put(str(ROOT / "_lib_patch/php-runtime/Dockerfile"), "/Users/admin/php-runtime/Dockerfile")
sftp.close()
_, stdout, _ = c.exec_command(
    "ls -l /Users/admin/php-runtime/; echo '--- Dockerfile 前 20 行 ---'; head -20 /Users/admin/php-runtime/Dockerfile",
    timeout=60)
print(stdout.read().decode("utf-8", "replace"))
c.close()
