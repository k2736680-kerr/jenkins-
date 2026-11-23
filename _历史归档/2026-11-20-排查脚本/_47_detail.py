# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins bash -lc '"
    "B=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/47; "
    "echo === build.xml ===; grep -E \"result|building|duration|displayName\" $B/build.xml; "
    "echo === log lines ===; wc -l $B/log; "
    "echo === finished ===; grep Finished $B/log | tail -3; "
    "echo === dockerfile/repo in log ===; "
    "sed \"s/\\x1b\\[[0-9;]*m//g\" $B/log | grep -E \"8\\.2-prod|8\\.5-fpm|guangzhou|southeast|dockerfileDir|CI 先构建|skipTest|VERIFY|Finished|ERROR\" | head -40; "
    "echo === latest builds ===; ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -5"
    "'",
    timeout=60,
)
print(o.read().decode("utf-8", "replace"))

# Find java in jenkins image
_, o, _ = c.exec_command(
    "docker exec jenkins bash -lc 'ls /opt/java/openjdk/bin/java 2>/dev/null; ls /usr/lib/jvm/*/bin/java 2>/dev/null; which java; type java; ls /usr/bin/java 2>/dev/null'",
    timeout=30,
)
print("java:", o.read().decode())

# Reload with full java path
reload = r'''
import jenkins.model.Jenkins
def j = Jenkins.instance.getItemByFullName('moyoung-service/vega/vega-server')
j.doReload()
println 'RELOADED'
def s = j.definition.script
s.readLines().findAll { it =~ /dockerfileDir|imageRepo|skipTest|8\.5|runtimeImage/ }.each { println it.trim() }
'''
sftp = c.open_sftp()
with sftp.file("/tmp/reload_job.groovy", "w") as f:
    f.write(reload)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/reload_job.groovy jenkins:/tmp/reload_job.groovy && "
    "docker exec jenkins bash -lc '"
    "J=/opt/java/openjdk/bin/java; "
    "[ -x \"$J\" ] || J=$(ls /usr/lib/jvm/*/bin/java 2>/dev/null | head -1); "
    "echo JAVA=$J; "
    "curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o /tmp/jenkins-cli.jar; "
    "$J -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080/ groovy = < /tmp/reload_job.groovy"
    "'",
    timeout=90,
)
print("reload:", o.read().decode())
print("err:", e.read().decode()[:600])
c.close()
