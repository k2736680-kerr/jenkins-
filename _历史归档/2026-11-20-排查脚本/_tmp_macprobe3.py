import paramiko

# 用 RemotingDiagnostics 但避免嵌套脚本变量问题：直接把命令拼成单行
cmds = " ; ".join([
    'echo ARCH=$(uname -m)',
    'echo DOCKER=$(docker --version 2>&1 | head -1)',
    'docker info --format "SERVER={{.ServerVersion}} ARCH={{.Architecture}}" 2>&1 | head -1',
    'docker run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | tail -1',
    'echo COMPOSE=$(docker compose version 2>&1 | head -1)',
    'df -h / | tail -1',
    'curl -s -o /dev/null -m 6 -w "proxy155=%{http_code}" http://10.0.30.155:17887 2>&1',
    'echo',
    'curl -s -o /dev/null -m 8 -w "aliyun=%{http_code}" https://mirrors.aliyun.com/composer/packages.json 2>&1',
    'echo',
    'whoami',
])

inner = f"def pb = new ProcessBuilder(['bash','-lc', '{cmds}'])\npb.redirectErrorStream(true)\ndef p = pb.start()\ndef r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))\ndef line\nwhile ((line = r.readLine()) != null) println line\nprintln 'exit=' + p.waitFor()\n"

groovy = (
    "import jenkins.model.Jenkins\n"
    "import hudson.util.RemotingDiagnostics\n"
    "def script = " + repr(inner).replace("\\n", "\\n") + "\n"
    "def c = Jenkins.instance.getComputer('mac-arm64')\n"
    "if (c?.channel == null) { println 'OFFLINE'; return }\n"
    "println RemotingDiagnostics.executeGroovy(script, c.channel)\n"
)

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/macprobe3.groovy", "w") as f:
    f.write(groovy)
sftp.close()
_, stdout, _ = c.exec_command(
    "docker cp /tmp/macprobe3.groovy jenkins:/tmp/macprobe3.groovy && "
    "docker exec jenkins bash -lc '/opt/java/openjdk/bin/java -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080 -http -auth admin:crrepa123 groovy = < /tmp/macprobe3.groovy'",
    timeout=300,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
