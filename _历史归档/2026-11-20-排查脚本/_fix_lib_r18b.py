# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, t=120):
    _, o, e = c.exec_command(cmd, timeout=t)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

out, _ = run("docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy")
g = out

# 1) 验证阶段写入 env.CD_RUNTIME_IMAGE
if "CD_RUNTIME_IMAGE" not in g:
    g = g.replace(
        "if (env.CD_SKIP_TEST == 'true') { echo 'skipTestDeploy: 跳过测试服部署' }",
        "if (env.CD_SKIP_TEST == 'true') { echo 'skipTestDeploy: 跳过测试服部署' }\n"
        "                        env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()\n"
        "                        if (env.CD_RUNTIME_IMAGE) { echo \"runtimeImage=${env.CD_RUNTIME_IMAGE}\" }",
    )
    print("added CD_RUNTIME_IMAGE env")

# 2) withEnv 里用 env.CD_RUNTIME_IMAGE，避免 runPhpImageDeploy 作用域问题
g = g.replace(
    '"RUNTIME_IMAGE=${runtimeImage ?: \'\'}",',
    '"RUNTIME_IMAGE=${env.CD_RUNTIME_IMAGE ?: \'\'}",',
)
# 若写成了别的形式
g = g.replace(
    '"RUNTIME_IMAGE=${runtimeImage ?: \'\'}"',
    '"RUNTIME_IMAGE=${env.CD_RUNTIME_IMAGE ?: \'\'}"',
)

# 3) 确保 PLATFORM_ARGS 真正加到 docker build（看现有逻辑）
# 打印 build 段
idx = g.find("RUNTIME_IMAGE_ARGS")
print("build snippet:\n", g[idx:idx+1200] if idx>0 else "NOT FOUND")

# 4) 测发 stage：prod 轨道且 skip test 时不要跑测发
# 找到 "部署测试" 相关 when —— 已有 CD_TRACK==prod 的测发
# 把 prod 测发条件加上 SKIP
old = """env.CD_TRACK == 'prod'
                            env.CD_VERIFY_OK == 'true'"""
# too broad. Look for CD_TEST_DEPLOYED assignment area.

# 给所有 image 部署调用带上 runtimeImage 到 map（可选）
# 主要靠 env.CD_RUNTIME_IMAGE

# 5) prod 轨道测发 when：增加 CD_SKIP_TEST
# 常见片段：want 测发 before 审批
import re
# 把「正式轨道先测发」的 when 里加上 skip 判断
# 搜索 stage 部署测试（正式前）
for m in re.finditer(r"stage\('([^']+)'\)", g):
    pass

# 更稳：在测发 steps 开头若 CD_SKIP_TEST 则直接标成功跳过
# 找到 env.CD_TEST_DEPLOYED = 'true' 的测发成功赋值前的 when prod

# 替换：prod 且验证通过的测发 when
g2 = g
# pattern used for pre-prod test deploy
pats = [
    (
        "env.CD_TRACK == 'prod' &&\n                            env.SKIP_DEPLOY != 'true' &&\n                            env.CD_VERIFY_OK == 'true'",
        "env.CD_TRACK == 'prod' &&\n                            env.SKIP_DEPLOY != 'true' &&\n                            env.CD_SKIP_TEST != 'true' &&\n                            env.CD_VERIFY_OK == 'true'",
    ),
]
count = 0
for a, b in pats:
    if a in g2:
        g2 = g2.replace(a, b)
        count += 1
print("preprod test when patches:", count)

# 若 skip test，在验证结束时直接 CD_TEST_DEPLOYED=true 以免其它逻辑依赖
if "CD_SKIP_TEST == 'true') { env.CD_TEST_DEPLOYED" not in g2:
    g2 = g2.replace(
        "env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()",
        "env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()\n"
        "                        if (env.CD_SKIP_TEST == 'true') { env.CD_TEST_DEPLOYED = 'true' }",
    )
    # if CD_RUNTIME_IMAGE block missing different form
    if "if (env.CD_SKIP_TEST == 'true') { env.CD_TEST_DEPLOYED = 'true' }" not in g2:
        g2 = g2.replace(
            "if (env.CD_SKIP_TEST == 'true') { echo 'skipTestDeploy: 跳过测试服部署' }",
            "if (env.CD_SKIP_TEST == 'true') {\n"
            "                            echo 'skipTestDeploy: 跳过测试服部署'\n"
            "                            env.CD_TEST_DEPLOYED = 'true'\n"
            "                        }",
        )
    print("set CD_TEST_DEPLOYED when skip test")

# PLATFORM: ensure --platform is passed
if "PLATFORM_ARGS=\"--platform" not in g2 and "IMAGE_PLATFORM" in g2:
    # find where PLATFORM_ARGS is set empty and add assignment
    if 'PLATFORM_ARGS=""' in g2 and "PLATFORM_ARGS=\"--platform" not in g2:
        g2 = g2.replace(
            'PLATFORM_ARGS=""',
            'PLATFORM_ARGS=""\n'
            '                    if [ -n "${IMAGE_PLATFORM:-}" ]; then PLATFORM_ARGS="--platform ${IMAGE_PLATFORM}"; fi',
            1,
        )
        print("added PLATFORM_ARGS from IMAGE_PLATFORM")
    # ensure docker build uses it
    if "docker build --network=host ${PROXY_ARGS}" in g2 and "docker build ${PLATFORM_ARGS}" not in g2:
        g2 = g2.replace(
            "docker build --network=host ${PROXY_ARGS}",
            "docker build ${PLATFORM_ARGS} --network=host ${PROXY_ARGS}",
        )
        print("injected PLATFORM_ARGS into docker build")

run(
    "docker exec -u root jenkins cp /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy.bak.r18b"
)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCd.r18b", "w") as f:
    f.write(g2)
sftp.close()
run(
    "docker cp /tmp/phpCd.r18b jenkins:/tmp/phpCd.r18b && "
    "docker exec -u root jenkins cp /tmp/phpCd.r18b /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy"
)
out, _ = run(
    "docker exec jenkins grep -nE 'CD_RUNTIME_IMAGE|PLATFORM_ARGS=|CD_TEST_DEPLOYED = .true.|RUNTIME_IMAGE_ARGS|docker build' "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -50"
)
print(out)
c.close()
print("fixed")
