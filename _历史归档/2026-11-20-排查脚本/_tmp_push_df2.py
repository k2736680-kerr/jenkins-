import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.33.68", username="admin", password="5555", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(str(ROOT / "_lib_patch/php-runtime/Dockerfile"), "/Users/admin/php-runtime/Dockerfile")
sftp.close()
_, stdout, _ = c.exec_command("grep -n 'libpq-dev' /Users/admin/php-runtime/Dockerfile", timeout=60)
print(stdout.read().decode("utf-8", "replace"))
c.close()
