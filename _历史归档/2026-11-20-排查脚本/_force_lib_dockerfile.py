# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

out, _ = run(
    "docker exec jenkins cat /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy"
)
src = out
old = '''def materializeVegaDockerContext(String dockerfileDir) {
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
    }'''

new = '''def materializeVegaDockerContext(String dockerfileDir) {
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
        def text = null
        try { text = libraryResource("vega-server/${dockerfileDir}/${name}") } catch (Throwable t0) {
            try { text = libraryResource("php/${name}") } catch (Throwable t1) { text = null }
        }
        // Dockerfile：库有定稿则覆盖业务仓旧副本（避免 keep 住缺 Ignition 修复的旧文件）
        // 其它文件：业务仓已有则保留
        if (name == 'Dockerfile' && text) {
            writeFile file: dest, text: text
            echo "seeded library (force): ${dest}"
            return
        }
        if (fileExists(dest)) {
            echo "keep business-repo: ${dest}"
            return
        }
        if (!text) {
            if (name == 'Dockerfile') { error("缺少 Dockerfile：业务仓与共享库都没有 ${dest}") }
            echo "skip missing resource ${name}"
            return
        }
        writeFile file: dest, text: text
        echo "seeded library: ${dest}"
    }'''

if old not in src:
    print("OLD BLOCK NOT FOUND")
    idx = src.find("def materializeVegaDockerContext")
    print(src[idx:idx+800])
    sys.exit(1)

src2 = src.replace(old, new, 1)
sftp = c.open_sftp()
with sftp.file("/tmp/phpCdPipeline.groovy.mat", "w") as f:
    f.write(src2)
sftp.close()

out, err = run(
    """
set -e
docker cp /tmp/phpCdPipeline.groovy.mat jenkins:/tmp/phpCdPipeline.groovy.mat
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp /tmp/phpCdPipeline.groovy.mat $M/vars/phpCdPipeline.groovy
cd $M
git add vars/phpCdPipeline.groovy
git -c user.email=ops@local -c user.name=ops commit -m "r18i: force library Dockerfile over stale business-repo copy"
git log -1 --oneline
grep -n "seeded library (force)" vars/phpCdPipeline.groovy
'
"""
)
print(out)
print(err[:500])

out, _ = run(
    "docker exec jenkins bash -lc '"
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -5; "
    "NB=$(ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -1); "
    "echo NEWEST=$NB; "
    "L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/$NB/log; "
    "tail -5 $L | sed \"s/\\x1b\\[[0-9;]*m//g\"; "
    "grep -E \"Started by|seeded library \\(force\\)|keep business-repo: docker/8.5-fpm/Dockerfile|Finished|Ignition\" $L 2>/dev/null | tail -15'"
)
print("build now:\n", out)
c.close()
