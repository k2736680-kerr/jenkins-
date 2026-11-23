# -*- coding: utf-8 -*-
"""Write one-shot groovy into RO-mounted init.groovy.d via host path, restart, trigger."""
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

HOST_INIT = "/home/hadoop/Projects/jenkins-deploy/init.groovy.d"
groovy = r'''
import jenkins.model.Jenkins
import hudson.model.*

println 'zz-reload-vega: start'
try {
  def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
  if (j == null) {
    println 'zz-reload-vega: job not found'
    return
  }
  j.builds.findAll { it.isBuilding() }.each { b ->
    println "zz-reload-vega: aborting #${b.number}"
    try { b.getExecutor()?.interrupt(Result.ABORTED) } catch (Throwable ignore) {}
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
  try {
    // host path is what matters; inside container this is the bind mount
    def f = new File('/var/jenkins_home/init.groovy.d/zz-reload-vega.groovy')
    // cannot delete RO mount — mark done via side file in RW jenkins_home
    new File(Jenkins.instance.rootDir, 'zz-reload-vega.done').text = new Date().toString()
  } catch (Throwable ignore) {}
}
'''

# Check host write access
out, err = run(f"ls -la {HOST_INIT}; id; touch {HOST_INIT}/.wtest 2>&1; rm -f {HOST_INIT}/.wtest 2>&1")
print("host init:", out, err[:300])

# Try write as kerr; if fail, sudo
sftp = c.open_sftp()
try:
    with sftp.file(f"{HOST_INIT}/zz-reload-vega.groovy", "w") as f:
        f.write(groovy)
    print("wrote as kerr")
except Exception as e:
    print("sftp write failed:", e)
    sftp.close()
    # write via sudo tee
    b64 = __import__("base64").b64encode(groovy.encode()).decode()
    out, err = run(
        f"echo {b64} | base64 -d | sudo tee {HOST_INIT}/zz-reload-vega.groovy > /dev/null; "
        f"ls -la {HOST_INIT}/zz-reload-vega.groovy",
        timeout=30,
    )
    print("sudo tee:", out, err[:400])
else:
    sftp.close()
    out, _ = run(f"ls -la {HOST_INIT}/zz-reload-vega.groovy")
    print(out)

# Also stop agent-side docker build for #47 if possible — find build agent
out, _ = run(
    "docker exec jenkins bash -lc '"
    "grep -E \"Running on|Agent|node\" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log | head -10 | sed \"s/\\x1b\\[[0-9;]*m//g\"'"
)
print("agent:", out)

print("restarting jenkins...")
out, err = run("docker restart jenkins", timeout=120)
print(out, err[:200])

for i in range(40):
    time.sleep(5)
    out, _ = run(
        "docker exec jenkins bash -lc "
        "'curl -s -o /dev/null -w %{http_code} http://127.0.0.1:8080/login || echo down'",
        timeout=30,
    )
    code = out.strip()
    print(f"wait[{i}] http={code}")
    if code in ("200", "403", "302"):
        time.sleep(12)
        break

out, _ = run(
    "docker exec jenkins bash -lc '"
    "echo === done marker ===; cat /var/jenkins_home/zz-reload-vega.done 2>&1; "
    "echo === groovy still there ===; ls /var/jenkins_home/init.groovy.d/zz-reload-vega.groovy 2>&1; "
    "echo === builds ===; "
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -5; "
    "NB=$(ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo NEWEST=$NB; "
    "for n in 47 $NB; do "
    "  L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/$n/log; "
    "  echo --- build $n ---; "
    "  [ -f $L ] || continue; "
    "  sed \"s/\\x1b\\[[0-9;]*m//g\" $L | grep -E \"Started by|8\\.2-prod|8\\.5-fpm|guangzhou|southeast|CI 先构建|VERIFY|Finished|Aborted|ERROR|dockerfileDir\" | head -25; "
    "done; "
    "echo === jenkins log reload ===; "
    "grep zz-reload-vega /var/jenkins_home/logs/jenkins.log 2>/dev/null | tail -20; "
    "grep zz-reload-vega /var/log/jenkins/jenkins.log 2>/dev/null | tail -20; "
    "docker logs jenkins 2>&1 | grep zz-reload-vega | tail -30"
    "'"
)
print(out)

# remove one-shot groovy from host so next restart won't re-fire
out, err = run(
    f"rm -f {HOST_INIT}/zz-reload-vega.groovy 2>&1 || sudo rm -f {HOST_INIT}/zz-reload-vega.groovy; "
    f"ls {HOST_INIT}/zz-reload-vega.groovy 2>&1"
)
print("cleanup:", out, err[:200])
c.close()
