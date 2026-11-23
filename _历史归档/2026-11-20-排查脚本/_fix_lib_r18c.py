# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    "docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=60,
)
g = o.read().decode("utf-8", "replace")

# 跨架构 build 也要带 RUNTIME_IMAGE_ARGS
replacements = [
    (
        "docker buildx build --network=host --load ${PLATFORM_ARGS} ${PROXY_ARGS} ${PREBUILT_ARGS}",
        "docker buildx build --network=host --load ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS}",
    ),
    (
        "docker build --network=host ${PLATFORM_ARGS} ${PROXY_ARGS} ${PREBUILT_ARGS}",
        "docker build --network=host ${PLATFORM_ARGS} ${PROXY_ARGS} ${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS}",
    ),
]
for a, b in replacements:
    if a in g:
        if "RUNTIME_IMAGE_ARGS} ${PREBUILT" in g and a.replace("${PREBUILT_ARGS}", "${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS}") in g:
            print("already:", a[:50])
        else:
            g = g.replace(a, b)
            print("patched:", a[:60])
    else:
        print("missing:", a[:60])

# CI runtime 镜像构建是否也要 platform？看 ci 段
if "ciImageTag" in g and "docker build --network=host" in g:
    # dump lines around first docker build for CI
    idx = g.find("CI start image")
    print("CI area exists", idx > 0)

sftp = c.open_sftp()
with sftp.file("/tmp/phpCd.r18c", "w") as f:
    f.write(g)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/phpCd.r18c jenkins:/tmp/phpCd.r18c && "
    "docker exec -u root jenkins cp /tmp/phpCd.r18c /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy && "
    "docker exec jenkins grep -n 'RUNTIME_IMAGE_ARGS' /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy",
    timeout=60,
)
print(o.read().decode())
print(e.read().decode()[:300])

# 确认 job 剧本含 skipTestDeploy 且库生效：file:// 库用的是 mirror 路径
_, o, _ = c.exec_command(
    "docker exec jenkins grep -E 'remote|jenkins-library|file://' /var/jenkins_home/config.xml | head -20",
    timeout=30,
)
print("global lib:\n", o.read().decode())
c.close()
