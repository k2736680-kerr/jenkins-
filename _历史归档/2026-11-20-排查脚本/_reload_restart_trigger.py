# -*- coding: utf-8 -*-
"""Drop one-shot init.groovy → restart Jenkins → reload job + trigger VERIFY_ONLY=true TARGET=prod."""
import sys
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

groovy = r'''
import jenkins.model.Jenkins
import hudson.model.*

def log = java.util.logging.Logger.getLogger('zz-reload-vega')
try {
  def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
  if (j == null) {
    println 'zz-reload-vega: job not found'
    return
  }
  // abort in-flight builds (wrong old script)
  j.builds.findAll { it.isBuilding() }.each { b ->
    println "zz-reload-vega: aborting #${b.number}"
    b.getExecutor()?.interrupt(Result.ABORTED)
  }
  j.doReload()
  j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
  def lines = j.definition.script.readLines().findAll {
    it.contains('dockerfileDir') || it.contains('imageRepo') || it.contains('skipTest') || it.contains('runtimeImage')
  }
  println 'zz-reload-vega AFTER: ' + lines

  def params = [
    new StringParameterValue('BRANCH', 'main'),
    new BooleanParameterValue('VERIFY_ONLY', true),
    new StringParameterValue('TARGET', 'prod'),
  ]
  def f = j.scheduleBuild2(0, new CauseAction(new Cause.UserIdCause('SYSTEM')), new ParametersAction(params))
  println 'zz-reload-vega scheduled: ' + f
} catch (Throwable t) {
  println 'zz-reload-vega ERROR: ' + t
  t.printStackTrace()
} finally {
  // self-delete so it only runs once
  def f = new File(Jenkins.instance.rootDir, 'init.groovy.d/zz-reload-vega.groovy')
  if (f.exists()) {
    f.delete()
    println 'zz-reload-vega: deleted self'
  }
}
'''

sftp = c.open_sftp()
with sftp.file("/tmp/zz-reload-vega.groovy", "w") as f:
    f.write(groovy)
sftp.close()

out, err = run(
    "docker cp /tmp/zz-reload-vega.groovy "
    "jenkins:/var/jenkins_home/init.groovy.d/zz-reload-vega.groovy && "
    "docker exec jenkins bash -lc 'ls -l /var/jenkins_home/init.groovy.d/zz-reload-vega.groovy'"
)
print(out, err[:200])

print("restarting jenkins...")
out, err = run("docker restart jenkins", timeout=120)
print("restart:", out, err[:200])

# wait until Jenkins is up
for i in range(36):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'",
        timeout=30,
    )
    code = out.strip()
    print(f"wait[{i}] http={code}")
    if code in ("200", "403", "302", "301"):
        # give init.groovy a moment
        time.sleep(8)
        break

# verify
out, _ = run(
    "docker exec jenkins bash -lc '"
    "echo === init gone? ===; "
    "ls /var/jenkins_home/init.groovy.d/zz-reload-vega.groovy 2>&1; "
    "echo === latest builds ===; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -5; "
    "echo === #47 result ===; "
    "grep -E \"<result>|Aborted|Finished\" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/build.xml /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log 2>/dev/null | head -10; "
    "NB=$(ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo === newest=$NB ===; "
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/$NB/log; "
    "if [ -f \"$L\" ]; then sed \"s/\\x1b\\[[0-9;]*m//g\" \"$L\" | grep -E \"8\\.2-prod|8\\.5-fpm|guangzhou|southeast|dockerfileDir|CI 先构建|VERIFY|Started by|skipTest|runtime\" | head -30; fi"
    "'"
)
print(out)
c.close()
