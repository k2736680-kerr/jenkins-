import paramiko

groovy = r'''
import jenkins.model.Jenkins
println "=== Jenkins nodes ==="
Jenkins.instance.computers.each { c ->
  println "name=" + c.nodeName + " offline=" + c.isOffline() + " labels=[" + (c.node?.labelString ?: "") + "] executors=" + c.numExecutors
}
'''
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/nodes2.groovy", "w") as f:
    f.write(groovy)
sftp.close()
_, stdout, _ = c.exec_command(
    "docker cp /tmp/nodes2.groovy jenkins:/tmp/nodes2.groovy && "
    "docker exec jenkins bash -lc '/opt/java/openjdk/bin/java -jar /tmp/jenkins-cli.jar -s http://127.0.0.1:8080 -http -auth admin:crrepa123 groovy = < /tmp/nodes2.groovy'",
    timeout=90,
)
print(stdout.read().decode("utf-8", "replace"))
c.close()
