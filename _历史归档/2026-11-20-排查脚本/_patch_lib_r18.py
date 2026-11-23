# -*- coding: utf-8 -*-
"""
把 r18 定稿打进 jenkins-library-mirror，并改 materialize / RUNTIME_IMAGE / 免测发门禁。
然后更新 vega-server 任务剧本。
"""
import io
import os
import re
import sys
import tarfile
import time
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
ROOT = os.path.dirname(os.path.abspath(__file__))
DING = os.path.join(ROOT, "定稿")

FILES = [
    ("app.Dockerfile", "Dockerfile"),
    ("start-container", "start-container"),
    ("fatal-watchdog", "fatal-watchdog"),
    ("supervisord.conf", "supervisord.conf"),
    ("php-fpm.conf", "php-fpm.conf"),
    ("nginx.conf", "nginx.conf"),
    ("default.conf", "default.conf"),
    (".dockerignore", ".dockerignore"),
    ("image-deploy.sh", "image-deploy.sh"),
    ("docker-compose.tpl.yaml", "docker-compose.tpl.yaml"),
]


def read_ding(name):
    with open(os.path.join(DING, name), "r", encoding="utf-8") as f:
        return f.read()


JF = read_ding("vega-server-prod.Jenkinsfile")
# 补 skipTestDeploy，避免必须先测发
if "skipTestDeploy" not in JF:
    JF = JF.replace(
        "    enableProd               : true,",
        "    enableProd               : true,\n"
        "    skipTestDeploy           : true,   // 本阶段只接正式服，不强制测发",
    )

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect(
    "10.0.30.155",
    username="kerr",
    password="hdfs@100.com",
    timeout=20,
    allow_agent=False,
    look_for_keys=False,
)


def run(cmd, timeout=180):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")


# ---- 1) 打包资源到 /tmp/r18-res.tar.gz ----
buf = io.BytesIO()
with tarfile.open(fileobj=buf, mode="w:gz") as tar:
    for src, dest in FILES:
        data = read_ding(src).encode("utf-8")
        # Dockerfile 名特殊
        info = tarfile.TarInfo(name=f"res/{dest}")
        info.size = len(data)
        info.mtime = int(time.time())
        mode = 0o755 if dest in ("start-container", "fatal-watchdog", "image-deploy.sh") else 0o644
        info.mode = mode
        tar.addfile(info, io.BytesIO(data))
    # also php/ aliases for libraryResource('php/...')
    for src, dest in FILES:
        if dest in ("image-deploy.sh", "docker-compose.tpl.yaml", ".dockerignore") or dest.endswith(
            (".conf", "start-container", "fatal-watchdog", "supervisord.conf", "Dockerfile")
        ):
            data = read_ding(src).encode("utf-8")
            info = tarfile.TarInfo(name=f"php/{dest}")
            info.size = len(data)
            info.mtime = int(time.time())
            info.mode = 0o755 if dest.endswith(".sh") or dest in ("start-container", "fatal-watchdog") else 0o644
            tar.addfile(info, io.BytesIO(data))

sftp = c.open_sftp()
with sftp.file("/tmp/r18-res.tar.gz", "wb") as f:
    f.write(buf.getvalue())
print("uploaded bundle", len(buf.getvalue()))

# ---- 2) 在 jenkins 容器内落文件 ----
install = r'''
set -euo pipefail
LIB=/var/jenkins_home/jenkins-library-mirror
cd /tmp
tar xzf /tmp/r18-res.tar.gz
mkdir -p "$LIB/resources/vega-server/docker/8.5-fpm"
mkdir -p "$LIB/resources/php"

# 业务路径（materialize 旧逻辑读 vega-server/<dir>/...）
cp -a res/. "$LIB/resources/vega-server/docker/8.5-fpm/"
# 扁平 php 资源（新 materialize 读 php/...）
cp -a php/. "$LIB/resources/php/"
# deploy 脚本覆盖
cp -a php/image-deploy.sh "$LIB/resources/php/image-deploy.sh"
chmod 755 "$LIB/resources/vega-server/docker/8.5-fpm/start-container" \
          "$LIB/resources/vega-server/docker/8.5-fpm/fatal-watchdog" \
          "$LIB/resources/php/start-container" \
          "$LIB/resources/php/fatal-watchdog" \
          "$LIB/resources/php/image-deploy.sh" 2>/dev/null || true

echo "=== 8.5-fpm resources ==="
ls -la "$LIB/resources/vega-server/docker/8.5-fpm/"
echo "=== php resources (partial) ==="
ls "$LIB/resources/php/" | head -30
'''
with sftp.file("/tmp/r18_install.sh", "w") as f:
    f.write(install)
sftp.close()

out, err = run(
    "docker cp /tmp/r18-res.tar.gz jenkins:/tmp/r18-res.tar.gz && "
    "docker cp /tmp/r18_install.sh jenkins:/tmp/r18_install.sh && "
    "docker exec -u root jenkins bash /tmp/r18_install.sh"
)
print(out)
print(err[:400])

# ---- 3) 打补丁 phpCdPipeline.groovy ----
out, _ = run(
    "docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy"
)
groovy = out
if not groovy.strip():
    print("FAIL empty groovy")
    sys.exit(1)

# backup
run(
    "docker exec -u root jenkins cp -a /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy.bak.r18"
)

# 3a materialize 替换
old_mat = '''/** 把库内 PHP8.2 运行镜像文件写入工作区（业务仓未必已提交这些文件）。 */
def materializeVegaDockerContext(String dockerfileDir) {
    def rels = [
        'Dockerfile',
        'start-container',
        '.dockerignore',
        'nginx/nginx.conf',
        'nginx/sites-enabled/default.conf',
        'php/fpm/pool.d/www.conf',
    ]
    rels.each { name ->
        def dest = "${dockerfileDir}/${name}"
        def res = "vega-server/${dockerfileDir}/${name}"
        writeFile file: dest, text: libraryResource(res)
    }
    // docker build 只认上下文根目录的 .dockerignore
    writeFile file: '.dockerignore', text: libraryResource("vega-server/${dockerfileDir}/.dockerignore")
    sh "chmod +x '${dockerfileDir}/start-container'"
}'''

new_mat = '''/** r18：业务仓优先；缺省从 php/ 或 vega-server/<dir>/ 兜底。 */
def materializeVegaDockerContext(String dockerfileDir) {
    def rels = [
        'Dockerfile',
        'start-container',
        'fatal-watchdog',
        'supervisord.conf',
        'php-fpm.conf',
        'nginx.conf',
        'default.conf',
    ]
    rels.each { name ->
        def dest = "${dockerfileDir}/${name}"
        if (fileExists(dest)) {
            echo "keep business-repo: ${dest}"
            return
        }
        def text = null
        try { text = libraryResource("php/${name}") } catch (Throwable t1) {
            try { text = libraryResource("vega-server/${dockerfileDir}/${name}") } catch (Throwable t2) {
                if (name == 'Dockerfile') { error("缺少 Dockerfile：业务仓与共享库都没有 ${dest}") }
                echo "skip missing resource ${name}"
                return
            }
        }
        writeFile file: dest, text: text
        echo "seeded library: ${dest}"
    }
    if (!fileExists('.dockerignore')) {
        try {
            writeFile file: '.dockerignore', text: libraryResource('php/.dockerignore')
        } catch (Throwable t) {
            try {
                writeFile file: '.dockerignore', text: libraryResource("vega-server/${dockerfileDir}/.dockerignore")
            } catch (Throwable t2) { echo 'no .dockerignore in library' }
        }
    }
    sh "chmod +x '${dockerfileDir}/start-container' '${dockerfileDir}/fatal-watchdog' || true"
}'''

if old_mat in groovy:
    groovy = groovy.replace(old_mat, new_mat)
    print("patched materialize")
else:
    # 宽松匹配
    m = re.search(
        r"/\*\* 把库内 PHP8\.2.*?def materializeVegaDockerContext\(String dockerfileDir\) \{.*?\n\}",
        groovy,
        re.S,
    )
    if m:
        groovy = groovy[: m.start()] + new_mat + groovy[m.end() :]
        print("patched materialize via regex")
    else:
        print("WARN materialize block not found exactly")

# 3b runtimeImage 配置读取（在 imageRepo 附近）
if "runtimeImage" not in groovy or "cfg.runtimeImage" not in groovy:
    groovy = groovy.replace(
        "def imageRepo = firstText(cfg.imageRepo,",
        "def runtimeImage = firstText(cfg.runtimeImage, '')\n"
        "    def skipTestDeploy = cfg.skipTestDeploy == true || cfg.skipTestDeploy?.toString() == 'true'\n"
        "    def imageRepo = firstText(cfg.imageRepo,",
    )
    print("added runtimeImage/skipTestDeploy vars")
else:
    if "skipTestDeploy" not in groovy:
        groovy = groovy.replace(
            "def enableProd = cfg.enableProd == true || cfg.enableProd?.toString() == 'true'",
            "def enableProd = cfg.enableProd == true || cfg.enableProd?.toString() == 'true'\n"
            "    def skipTestDeploy = cfg.skipTestDeploy == true || cfg.skipTestDeploy?.toString() == 'true'\n"
            "    def runtimeImage = firstText(cfg.runtimeImage, '')",
        )
        print("added skipTestDeploy/runtimeImage near enableProd")

# 3c VERIFY 阶段设 CD_SKIP_TEST
needle = "env.SKIP_DEPLOY = 'false'"
if "CD_SKIP_TEST" not in groovy:
    groovy = groovy.replace(
        needle,
        "env.SKIP_DEPLOY = 'false'\n"
        "                        env.CD_SKIP_TEST = (skipTestDeploy || !(cfg.deployHost ?: '').toString().trim()) ? 'true' : 'false'\n"
        "                        if (env.CD_SKIP_TEST == 'true') { echo 'skipTestDeploy: 跳过测试服部署' }",
    )
    print("added CD_SKIP_TEST")

# 3d 测试部署 when 增加跳过
groovy = groovy.replace(
    "env.CD_TRACK == 'test'\n",
    "env.CD_TRACK == 'test' && env.CD_SKIP_TEST != 'true'\n",
)
# prod 轨道里的测发 when —— 多处 CD_TRACK == 'prod' 用于测发，需更小心
# 审批/正式门禁：允许 skip test
groovy = groovy.replace(
    "env.CD_TRACK == 'prod' &&\n                            env.CD_TEST_DEPLOYED == 'true'",
    "env.CD_TRACK == 'prod' &&\n                            (env.CD_TEST_DEPLOYED == 'true' || env.CD_SKIP_TEST == 'true')",
)
print("patched prod gates for skip test")

# 3e docker build 传 RUNTIME_IMAGE；部署传 compose 模板
# 在 withEnv FULL_IMAGE 块加入 RUNTIME_IMAGE
if "RUNTIME_IMAGE=" not in groovy:
    groovy = groovy.replace(
        '"FULL_IMAGE=${fullImage}",\n                "DOCKERFILE_DIR=${dockerfileDir}",\n                "IMAGE_PLATFORM=${imagePlatform ?: \'\'}",',
        '"FULL_IMAGE=${fullImage}",\n                "DOCKERFILE_DIR=${dockerfileDir}",\n                "IMAGE_PLATFORM=${imagePlatform ?: \'\'}",\n'
        '                "RUNTIME_IMAGE=${runtimeImage ?: \'\'}",',
    )
    # 在 docker build 行加 build-arg —— 找 PREBUILT_ARGS 使用处
    # 典型：docker build ... $PREBUILT_ARGS $PROXY_ARGS
    if "RUNTIME_IMAGE_ARGS" not in groovy:
        groovy = groovy.replace(
            'PREBUILT_ARGS="--build-arg PREBUILT_VENDOR=0"',
            'PREBUILT_ARGS="--build-arg PREBUILT_VENDOR=0"\n'
            '                    RUNTIME_IMAGE_ARGS=""\n'
            '                    if [ -n "${RUNTIME_IMAGE:-}" ]; then RUNTIME_IMAGE_ARGS="--build-arg RUNTIME_IMAGE=${RUNTIME_IMAGE}"; fi',
        )
        # inject into docker build command
        groovy2 = groovy
        # common pattern
        for pat in [
            "docker build ${PLATFORM_ARGS} --network=host ${PROXY_ARGS} ${PREBUILT_ARGS}",
            "docker build --network=host ${PROXY_ARGS} ${PREBUILT_ARGS}",
            "docker build --network=host $PROXY_ARGS $PREBUILT_ARGS",
            "docker build ${PLATFORM_ARGS} --network=host $PROXY_ARGS $PREBUILT_ARGS",
        ]:
            if pat in groovy2:
                groovy2 = groovy2.replace(
                    pat, pat.replace("${PREBUILT_ARGS}", "${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS}").replace(
                        "$PREBUILT_ARGS", "$RUNTIME_IMAGE_ARGS $PREBUILT_ARGS"
                    ),
                )
                print("patched build cmd pattern", pat[:40])
                break
        else:
            # fallback: after PREBUILT_ARGS assignment success path, replace generic
            m = re.search(r"docker build[^\n]+PREBUILT_ARGS[^\n]+", groovy2)
            if m:
                line = m.group(0)
                if "RUNTIME_IMAGE_ARGS" not in line:
                    newline = line.replace("${PREBUILT_ARGS}", "${RUNTIME_IMAGE_ARGS} ${PREBUILT_ARGS}").replace(
                        "$PREBUILT_ARGS", "$RUNTIME_IMAGE_ARGS $PREBUILT_ARGS"
                    )
                    groovy2 = groovy2.replace(line, newline)
                    print("patched build via regex:", newline[:120])
            else:
                print("WARN: docker build line with PREBUILT_ARGS not found")
        groovy = groovy2
    print("runtime image env wired")

# runPhpImageDeploy: pass hostGateway / legacy / compose template if possible
# Ensure libraryResource php/image-deploy.sh is used (already is)

# write groovy back
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.r18", "w") as f:
    f.write(groovy)
sftp.close()
out, err = run(
    "docker cp /tmp/phpCdPipeline.groovy.r18 jenkins:/tmp/phpCdPipeline.groovy.r18 && "
    "docker exec -u root jenkins cp /tmp/phpCdPipeline.groovy.r18 "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy"
)
print("groovy written", err[:200])

# sanity checks
out, _ = run(
    "docker exec jenkins grep -nE 'skipTestDeploy|RUNTIME_IMAGE|fatal-watchdog|seeded library|CD_SKIP_TEST' "
    "/var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -40"
)
print("sanity:\n", out)

# ---- 4) 更新任务 Jenkinsfile ----
# XML escape
def esc(s):
    return (
        s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace('"', "&quot;")
        .replace("'", "&apos;")
    )

out, _ = run(
    "docker cp jenkins:/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml "
    "/tmp/vega-server-config.xml"
)
sftp = c.open_sftp()
with sftp.file("/tmp/vega-server-config.xml", "r") as f:
    xml = f.read().decode("utf-8")

m = re.search(r"<script>.*?</script>", xml, re.S)
if not m:
    print("FAIL no script in config")
    sys.exit(1)
new_script = "<script>" + esc(JF) + "</script>"
xml = xml[: m.start()] + new_script + xml[m.end() :]

# ensure params exist
if "<name>VERIFY_ONLY</name>" not in xml:
    block = """
          <hudson.model.StringParameterDefinition>
            <name>TARGET</name>
            <description>空=测发；prod=审批后发正式（本任务 skipTestDeploy）</description>
            <defaultValue></defaultValue>
            <trim>true</trim>
          </hudson.model.StringParameterDefinition>
          <hudson.model.BooleanParameterDefinition>
            <name>VERIFY_ONLY</name>
            <description>true=只验证/构建，不部署</description>
            <defaultValue>false</defaultValue>
          </hudson.model.BooleanParameterDefinition>
"""
    bm = re.search(
        r"(<hudson\.model\.StringParameterDefinition>\s*<name>BRANCH</name>.*?</hudson\.model\.StringParameterDefinition>)",
        xml,
        re.S,
    )
    if bm:
        xml = xml[: bm.end()] + block + xml[bm.end() :]

with sftp.file("/tmp/vega-server-config.xml", "w") as f:
    f.write(xml)
sftp.close()
out, err = run(
    "docker cp /tmp/vega-server-config.xml "
    "jenkins:/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml"
)
print("job config updated", err[:200])

# verify script snippet
out, _ = run(
    "docker exec jenkins grep -E '8.5-fpm|skipTestDeploy|supervisor|guangzhou|VERIFY_ONLY' "
    "/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml | head -20"
)
print("job grep:\n", out)

# try reload via touching + groovy system script if possible
out, err = run(
    """docker exec -u root jenkins bash -lc '
# Jenkins 读 file:// 库，改 mirror 即生效于下次构建的 checkout？
# Global lib 若是 file:// 每次从 mirror 读，无需 reload library。
# 任务 config 需要 reload：
curl -fsSL http://127.0.0.1:8080/jnlpJars/jenkins-cli.jar -o /tmp/jenkins-cli.jar || true
# 用 Jenkins 内部的 Groovy hook
echo done
'"""
)
print(out, err[:300])
c.close()
print("DONE: library+job patched for r18. 请在 UI 保存/刷新任务后 Build: BRANCH=main VERIFY_ONLY=true TARGET=prod")
