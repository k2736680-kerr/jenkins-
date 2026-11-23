import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
_, stdout, _ = c.exec_command(
    "echo '=== 已有的 vega 镜像 ==='; "
    "docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}} {{.CreatedSince}}' | head -10; "
    "echo '=== 是否还在构建 ==='; "
    "ps -eo etime,cmd | grep 'docker build' | grep -v grep | head -2 | cut -c1-60; "
    "echo '=== 构建缓存大小 ==='; "
    "docker system df 2>/dev/null | head -4",
    timeout=90)
print(stdout.read().decode("utf-8", "replace"))
c.close()
