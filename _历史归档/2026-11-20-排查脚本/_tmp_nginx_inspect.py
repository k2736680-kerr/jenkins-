import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-prod/nginx/nginx.conf"), "/tmp/nginx.conf")
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-prod/nginx/sites-enabled/default.conf"), "/tmp/default.conf")
sftp.close()
_, stdout, _ = c.exec_command(
    "echo '=== 当前 nginx.conf 的日志路径 ==='; "
    "grep -nE 'error_log|access_log|pid' /tmp/nginx.conf | head -10; "
    "echo '=== site conf ==='; "
    "grep -nE 'error_log|access_log|root|listen' /tmp/default.conf | head -12",
    timeout=60,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
