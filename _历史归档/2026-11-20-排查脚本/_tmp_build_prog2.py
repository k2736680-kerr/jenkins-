import time
import paramiko

def conn(tries=5):
    last = None
    for _ in range(tries):
        try:
            c = paramiko.SSHClient()
            c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
            c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
                      timeout=25, allow_agent=False, look_for_keys=False, banner_timeout=25)
            return c
        except Exception as exc:
            last = exc
            time.sleep(5)
    raise last

c = conn()
_, stdout, _ = c.exec_command(
    "ps -eo etime,cmd 2>/dev/null | grep -E 'docker build.*arm64' | grep -v grep | head -1 | cut -c1-60; "
    "echo '--- 正在执行的步骤 ---'; "
    "ps -eo etime,cmd 2>/dev/null | grep -E 'aarch64-binfmt|composer|apt-get|docker-php-ext' | grep -v grep | head -3 | cut -c1-120; "
    "echo '--- 镜像是否已生成 ---'; "
    "docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}} {{.CreatedSince}}' | head -5",
    timeout=60,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
