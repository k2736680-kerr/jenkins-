# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
path = r"d:\AutoTestTools\Projects\jenkins自动化\定稿\image-deploy.sh"
with open(path, "r", encoding="utf-8") as f:
    text = f.read()
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
with sftp.file("/tmp/image-deploy.sh", "w") as f:
    f.write(text)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/image-deploy.sh jenkins:/tmp/image-deploy.sh && "
    "docker exec -u root jenkins bash -lc '"
    "cp /tmp/image-deploy.sh /var/jenkins_home/jenkins-library-mirror/resources/php/image-deploy.sh && "
    "cp /tmp/image-deploy.sh /var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/image-deploy.sh && "
    "chmod 755 /var/jenkins_home/jenkins-library-mirror/resources/php/image-deploy.sh && "
    "cd /var/jenkins_home/jenkins-library-mirror && "
    "git add resources/php/image-deploy.sh resources/vega-server/docker/8.5-fpm/image-deploy.sh && "
    "git -c user.email=r18@local -c user.name=r18 commit -m \"r18e: default REGISTRY_HOST guangzhou\" || true && "
    "git log -2 --oneline'",
    timeout=60,
)
print(o.read().decode())
print(e.read().decode()[:300])
# CI build uses RUNTIME?
_, o, _ = c.exec_command(
    "docker exec jenkins sed -n '145,200p' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=30,
)
print("==== CI build ====")
print(o.read().decode())
c.close()
