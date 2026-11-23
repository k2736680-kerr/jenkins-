import paramiko

inner = """
echo "=== arch / OS ==="
uname -m
sw_vers 2>/dev/null | head -3
echo "=== docker ==="
docker --version 2>&1
docker info --format 'server={{.ServerVersion}} arch={{.Architecture}} root={{.DockerRootDir}}' 2>&1 | head -3
echo "=== 能否跑容器 ==="
docker run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | tail -2
echo "=== compose ==="
docker compose version 2>&1 | head -1
echo "=== 磁盘 ==="
df -h / 2>/dev/null | tail -1
echo "=== 网络：能到 155 / 外网吗 ==="
curl -s -o /dev/null -m 6 -w "155_proxy=%{http_code}\\n" http://10.0.30.155:17887 2>&1 || echo 155_FAIL
curl -s -o /dev/null -m 8 -w "aliyun=%{http_code}\\n" https://mirrors.aliyun.com/composer/packages.json 2>&1 || echo ALI_FAIL
"""

groovy = (
    "import jenkins.model.Jenkins\n"
    "import hudson.util.RemotingDiagnostics\n"
    "def remoteScript = " + repr(inner) + "\n"
    "def c = Jenkins.instance.getComputer('mac-arm64')\n"
    "if (c?.channel == null) { println 'OFFLINE'; return }\n"
    "println RemotingDiagnostics.executeGroovy(remoteScript, c.channel)\n"
)

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/macchk.groovy", "w") as f:
    f.write(groovy)
sftp.close()
_, stdout, _ = c.exec_command(
    "docker cp /tmp/macchk.groovy jenkins:/tmp/macchk.groovy && "
    "docker exec jenkins bash -lc '/opt/java/openjdk/bin/java -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080 -http -auth admin:crrepa123 groovy = < /tmp/macchk.groovy'",
    timeout=200,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
