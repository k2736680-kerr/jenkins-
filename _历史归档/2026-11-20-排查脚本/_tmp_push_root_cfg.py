import paramiko
from pathlib import Path

ROOT = Path(r"d:\AutoTestTools\Projects\jenkins自动化")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
base = "/home/kerr/vega-build/docker/8.2-prod"
files = {
    "Dockerfile": ROOT / "_lib_patch/vega-server/docker/8.2-prod/Dockerfile",
    "start-container": ROOT / "_lib_patch/vega-server/docker/8.2-prod/start-container",
    "nginx/nginx.conf": ROOT / "_lib_patch/vega-server/docker/8.2-prod/nginx/nginx.conf",
    "php/fpm/pool.d/www.conf": ROOT / "_lib_patch/vega-server/docker/8.2-prod/php/fpm/pool.d/www.conf",
}
for rel, local in files.items():
    sftp.put(str(local), f"{base}/{rel}")
    print("put", rel)
sftp.close()
_, stdout, _ = c.exec_command(
    "chmod +x /home/kerr/vega-build/docker/8.2-prod/start-container; "
    "grep -n 'USER 0:0' /home/kerr/vega-build/docker/8.2-prod/Dockerfile; "
    "grep -n 'user root' /home/kerr/vega-build/docker/8.2-prod/nginx/nginx.conf /home/kerr/vega-build/docker/8.2-prod/php/fpm/pool.d/www.conf",
    timeout=60,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
