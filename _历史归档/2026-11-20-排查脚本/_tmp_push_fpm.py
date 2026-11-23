import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
c.exec_command("mkdir -p /home/kerr/vega-build/docker/8.2-fpm")[1].read()
base = "/home/kerr/vega-build/docker/8.2-fpm"
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-fpm/Dockerfile"), f"{base}/Dockerfile")
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-fpm/zz-rootless.conf"), f"{base}/zz-rootless.conf")
sftp.put(str(ROOT / "_lib_patch/vega-server/docker/8.2-fpm/start-container"), f"{base}/start-container")
sftp.close()
_, stdout, _ = c.exec_command(
    "chmod +x /home/kerr/vega-build/docker/8.2-fpm/start-container; "
    "ls -l /home/kerr/vega-build/docker/8.2-fpm/; "
    "echo '--- vendor ---'; ls -d /home/kerr/vega-build/vendor 2>/dev/null && du -sh /home/kerr/vega-build/vendor; "
    "echo '--- 基础镜像 ---'; docker images | grep -E 'php.*8.2|8.2-fpm' | head -5 || echo NO_PHP_IMAGE",
    timeout=90,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
