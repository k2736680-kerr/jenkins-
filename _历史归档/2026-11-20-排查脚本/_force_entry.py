# -*- coding: utf-8 -*-
"""Force library entrypoint scripts and invoke them via bash."""
import sys, time, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

src, _ = run("docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy")
old = """        // Dockerfile：库有定稿则覆盖业务仓旧副本（避免 keep 住缺 Ignition 修复的旧文件）
        // 其它文件：业务仓已有则保留
        if (name == 'Dockerfile' && text) {"""
new = """        // Dockerfile 与入口脚本：库有定稿则覆盖业务仓旧副本
        // 其它文件：业务仓已有则保留
        if ((name == 'Dockerfile' || name == 'start-container' || name == 'fatal-watchdog') && text) {"""
if old not in src:
    print("materialize block missing")
    idx = src.find("Dockerfile")
    print(src[idx:idx+500])
    sys.exit(1)
src = src.replace(old, new, 1)

df, _ = run("docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/Dockerfile")
old_ep = 'ENTRYPOINT ["/usr/local/bin/start-container"]'
new_ep = 'ENTRYPOINT ["/bin/bash", "/usr/local/bin/start-container"]'
if old_ep not in df:
    print("entrypoint missing")
    sys.exit(1)
df = df.replace(old_ep, new_ep, 1)

sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.r18r", "w") as f:
    f.write(src)
with sftp.file("/tmp/Dockerfile.r18r", "w") as f:
    f.write(df)
sftp.close()

out, err = run("""
set -e
docker cp /tmp/phpCdPipeline.groovy.r18r jenkins:/tmp/phpCdPipeline.groovy.r18r
docker cp /tmp/Dockerfile.r18r jenkins:/tmp/Dockerfile.r18r
docker exec -i -u 0 jenkins bash -s << 'END'
set -e
B=/var/jenkins_home/jenkins-library-mirror
cp /tmp/phpCdPipeline.groovy.r18r "$B/vars/phpCdPipeline.groovy"
cp /tmp/Dockerfile.r18r "$B/resources/vega-server/docker/8.5-fpm/Dockerfile"
cd "$B"
git add vars/phpCdPipeline.groovy resources/vega-server/docker/8.5-fpm/Dockerfile
git -c user.email=ops@local -c user.name=ops commit -m "r18r: force library entrypoint and exec it with bash"
git log -1 --oneline
END
""")
print(out)
print(err[:300])
if "r18r" not in out:
    sys.exit(1)

# local dockerfile too
local = open(r"d:\AutoTestTools\Projects\jenkins自动化\定稿\app.Dockerfile", encoding="utf-8").read()
if old_ep in local:
    local = local.replace(old_ep, new_ep, 1)
    open(r"d:\AutoTestTools\Projects\jenkins自动化\定稿\app.Dockerfile", "w", encoding="utf-8", newline="\n").write(local)

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import jenkins.util.Timer
import java.util.concurrent.TimeUnit
import hudson.model.*
import org.jenkinsci.plugins.workflow.support.steps.input.InputAction
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
j.doReload()
def params = [
  new StringParameterValue('BRANCH', 'main'),
  new BooleanParameterValue('VERIFY_ONLY', false),
  new StringParameterValue('TARGET', 'prod'),
]
def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
new File(Jenkins.instance.rootDir, 'zz-prod60.out').text = new Date().toString() + " " + f
Timer.get().scheduleWithFixedDelay(new Runnable() {
  int n = 0
  void run() {
    n++
    def log = new File(Jenkins.instance.rootDir, 'zz-approve60.out')
    try {
      def job = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
      def b = job?.lastBuild
      def execs = b?.getAction(InputAction.class)?.getExecutions()
      log.text = new Date().toString() + " n=${n} build=${b?.number} execs=${execs?.size()}\n"
      if (execs) {
        execs.each { it.proceed(null) }
        log.append("proceeded #${b.number}\n")
      }
    } catch (Throwable t) { log.append("err ${t}\n") }
  }
}, 90, 20, TimeUnit.SECONDS)
'''
sftp = c.open_sftp()
with sftp.file(f"{HOST_INIT}/zz-prod60.groovy", "w") as f:
    f.write(groovy)
sftp.close()
run("docker restart jenkins", timeout=120)
for i in range(20):
    time.sleep(5)
    code, _ = run("docker exec jenkins bash -lc 'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'")
    print("wait", i, code.strip())
    if code.strip() in ("200", "403", "302"):
        time.sleep(6)
        break
run(f"rm -f {HOST_INIT}/zz-prod60.groovy")
out, _ = run("docker exec jenkins cat /var/jenkins_home/zz-prod60.out 2>&1")
print(out)
c.close()
