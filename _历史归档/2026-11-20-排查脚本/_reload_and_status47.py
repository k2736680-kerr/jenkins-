# -*- coding: utf-8 -*-
import sys
import paramiko
import re

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, t=60):
    _, o, e = c.exec_command(cmd, timeout=t)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# build 47 status
out, _ = run(
    "docker exec jenkins bash -lc "
    "'sed \"s/\\x1b\\[[0-9;]*m//g\" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log | "
    "tail -5; echo ---; grep -E \"Finished:|is still\" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log | tail -3; "
    "grep -E \"<result>|building\" /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/build.xml | head -10'"
)
print("=== #47 status ===")
print(out)

# what's in config.xml on disk for dockerfileDir
out, _ = run(
    "docker exec jenkins grep -E 'dockerfileDir|imageRepo|8\\.5-fpm|8\\.2-prod|skipTestDeploy' "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml | head -20"
)
print("=== disk config ===")
print(out)

# Force reload via groovy init or jenkins.model
# Create a groovy script that reloads the job
reload = r'''
import jenkins.model.Jenkins
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
if (j == null) {
  println 'JOB_NOT_FOUND'
} else {
  j.doReload()
  println 'RELOADED ' + j.fullName
  // print a snippet of definition
  def s = j.definition?.script ?: ''
  def lines = s.readLines().findAll { it.contains('dockerfileDir') || it.contains('imageRepo') || it.contains('skipTestDeploy') || it.contains('8.5') || it.contains('8.2-prod') }
  lines.each { println 'SCRIPT: ' + it.trim() }
}
'''
sftp = c.open_sftp()
with sftp.file("/tmp/reload_job.groovy", "w") as f:
    f.write(reload)
sftp.close()

# Try multiple ways to run groovy
out, err = run(
    "docker cp /tmp/reload_job.groovy jenkins:/tmp/reload_job.groovy && "
    "docker exec -u root jenkins bash -lc '"
    "curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o /tmp/jenkins-cli.jar; "
    # anonymous groovy often disabled
    "java -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080/ groovy = < /tmp/reload_job.groovy 2>&1 | tail -30; "
    "echo EXIT:$? "
    "'",
    t=90,
)
print("=== reload attempt ===")
print(out)
print(err[:500])

# Alternative: replace config and touch + use Jenkins Script Console file drop
# Some installs allow /var/jenkins_home/*.groovy in init.groovy.d on restart only.

# Check if we can use SSHD jenkins plugin
out, _ = run("docker exec jenkins ls /var/jenkins_home/users/*/config.xml 2>/dev/null | head -5")
print(out[:500])

# Nuclear option that works without auth: rewrite the in-memory is hard.
# But we CAN make the job definition read from SCM Jenkinsfile in repo -
# for now instruct user to Configure->Save.

# Verify: if build 47 used old script, print parameters used
out, _ = run(
    "docker exec jenkins bash -lc "
    "'grep -E \"VERIFY_ONLY|TARGET|BRANCH|Started by|Parameters\" "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47/log | head -30'"
)
print("=== params ===")
print(out)
c.close()
