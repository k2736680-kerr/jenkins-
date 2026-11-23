import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-fpm/start-fpm-only"), "/tmp/start-fpm-only")
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_fix_exec.sh", "/tmp/fe.sh")
sftp.close()
_, stdout, _ = c.exec_command("bash /tmp/fe.sh 2>&1 | tail -20", timeout=600)
print(stdout.read().decode("utf-8", "replace"))
c.close()
