import base64
import paramiko

inner = "\n".join([
    'echo "=== arch ==="',
    'uname -m',
    'echo "=== docker ==="',
    'docker --version 2>&1',
    'docker info --format "server={{.ServerVersion}} arch={{.Architecture}}" 2>&1 | head -2',
    'echo "=== run arm64 container ==="',
    'docker run --rm --platform linux/arm64 alpine:3.19 uname -m 2>&1 | tail -2',
    'echo "=== compose ==="',
    'docker compose version 2>&1 | head -1',
    'echo "=== disk ==="',
    'df -h / 2>/dev/null | tail -1',
    'echo "=== network ==="',
    'curl -s -o /dev/null -m 6 -w "proxy155=%{http_code}\\n" http://10.0.30.155:17887 2>&1',
    'curl -s -o /dev/null -m 8 -w "aliyun=%{http_code}\\n" https://mirrors.aliyun.com/composer/packages.json 2>&1',
])
b64 = base64.b64encode(inner.encode()).decode()

groovy = (
    "import jenkins.model.Jenkins\n"
    "import hudson.util.RemotingDiagnostics\n"
    f'def b64 = "{b64}"\n'
    "def script = new String(b64.decodeBase64(), 'UTF-8')\n"
    "def remote = \"\"\"\n"
    "def f = new java.io.File('/tmp/macchk.sh')\n"
    "f.text = '''PLACEHOLDER'''\n"
    "f.setExecutable(true, true)\n"
    "def pb = new ProcessBuilder(['bash', f.absolutePath])\n"
    "pb.redirectErrorStream(true)\n"
    "def p = pb.start()\n"
    "def r = new BufferedReader(new InputStreamReader(p.getInputStream(), 'UTF-8'))\n"
    "String line\n"
    "while ((line = r.readLine()) != null) println line\n"
    "println 'exit=' + p.waitFor()\n"
    "\"\"\"\n"
    "def c = Jenkins.instance.getComputer('mac-arm64')\n"
    "if (c?.channel == null) { println 'OFFLINE'; return }\n"
    "println RemotingDiagnostics.executeGroovy(remote, c.channel)\n"
)

# 用脚本内容替换占位符（避免转义问题：脚本里没有三引号）
groovy = groovy.replace("'''PLACEHOLDER'''", "script")

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/macchk2.groovy", "w") as f:
    f.write(groovy)
sftp.close()
_, stdout, _ = c.exec_command(
    "docker cp /tmp/macchk2.groovy jenkins:/tmp/macchk2.groovy && "
    "docker exec jenkins bash -lc '/opt/java/openjdk/bin/java -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080 -http -auth admin:crrepa123 groovy = < /tmp/macchk2.groovy'",
    timeout=250,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
