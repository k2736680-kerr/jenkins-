import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
_, stdout, _ = c.exec_command(
    "pkill -f 'docker build --platform linux/arm64' && echo KILLED || echo NO_PROC; "
    "sleep 2; "
    "ps -eo cmd | grep -c 'docker build.*arm64' || true; "
    "echo '--- 基础镜像是否已有 ---'; "
    "docker images php --format '{{.Repository}}:{{.Tag}} {{.Size}}' | head -5; "
    "docker images docker.m.daocloud.io/library/php --format '{{.Repository}}:{{.Tag}} {{.Size}}' | head -5",
    timeout=90,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
