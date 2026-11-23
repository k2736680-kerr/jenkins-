import paramiko

# 通过 Jenkins 在 mac-arm64 上执行：用 Jenkins 的 FilePath 通道写脚本再跑
groovy = r'''
import jenkins.model.Jenkins
import hudson.FilePath
import hudson.Launcher
import hudson.util.StreamTaskListener

def comp = Jenkins.instance.getComputer('mac-arm64')
if (comp?.channel == null) { println 'OFFLINE'; return }
def root = new FilePath(comp.channel, comp.node?.remoteFS ?: '/tmp')
def f = root.child('mac_probe.sh')
f.copyFrom(new java.io.ByteArrayInputStream(System.getProperty('probe.script').getBytes('UTF-8')))
f.chmod(0755)

def listener = new StreamTaskListener(System.out)
def launcher = comp.node.createLauncher(listener)
def proc = launcher.launch().cmds('bash', f.getRemote()).stdout(listener).start()
println 'exit=' + proc.join()
f.delete()
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/mac_probe.groovy", "w") as f:
    f.write(groovy)
sftp.close()

# 先把脚本内容放到 jenkins 容器的系统属性里不方便，改用 sftp 传到 155 再让 groovy 读
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_mac_probe.sh", "/tmp/mac_probe.sh")
sftp.close()

cmd = (
    "docker cp /tmp/mac_probe.sh jenkins:/tmp/mac_probe.sh && "
    "docker cp /tmp/mac_probe.groovy jenkins:/tmp/mac_probe.groovy && "
    "docker exec jenkins bash -lc 'PROBE=$(cat /tmp/mac_probe.sh); "
    "export JAVA_OPTS=\"-Dprobe.script=$PROBE\"; "
    "/opt/java/openjdk/bin/java -Dprobe.script=\"$PROBE\" -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080 -http -auth admin:crrepa123 groovy = < /tmp/mac_probe.groovy'"
)
_, stdout, _ = c.exec_command(cmd, timeout=300)
print(stdout.read().decode("utf-8", "replace"))
c.close()
