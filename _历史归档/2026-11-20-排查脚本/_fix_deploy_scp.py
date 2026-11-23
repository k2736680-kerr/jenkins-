# -*- coding: utf-8 -*-
"""部署阶段补上 compose 模板 SCP 与 HOST_GATEWAY/LEGACY 等环境变量。"""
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

old = '''            sh \'\'\'
                set -euo pipefail
                REMOTE_USER="${DEPLOY_SSH_USER_OVERRIDE:-$SSH_USER}"
                if [ -z "$REMOTE_USER" ]; then REMOTE_USER="$SSH_USER"; fi
                echo "ssh as ${REMOTE_USER}@${DEPLOY_HOST}"
                umask 077
                envfile=$(mktemp)
                trap 'rm -f "$envfile"' EXIT
                {
                  printf "IMAGE=%s\\n" "$FULL_IMAGE"
                  printf "PUBLISH_PORT=%s\\n" "$PUBLISH_PORT"
                  printf "HEALTH_HOST=%s\\n" "$HEALTH_HOST"
                  printf "HEALTH_PATH=%s\\n" "$HEALTH_PATH"
                  printf "PROXY_PORT=%s\\n" "$PROXY_PORT"
                  printf "ENV_FILE=%s\\n" "$ENV_FILE"
                  printf "PROJECT=%s\\n" "$PROJECT"
                  printf "STACK=%s\\n" "$STACK"
                  printf "VOLUME_ROOT=%s\\n" "$VOLUME_ROOT"
                  printf "LOG_ROOT=%s\\n" "$LOG_ROOT"
                  printf "CONTAINER_NAME=%s\\n" "$CONTAINER_NAME"
                  printf "MIGRATE=%s\\n" "$MIGRATE"
                  printf "MIGRATE_CMD=\\"%s\\"\\n" "$MIGRATE_CMD"
                  printf "PROXY_CONTAINER=%s\\n" "$PROXY_CONTAINER"
                  printf "REGISTRY_USER=%s\\n" "$REGISTRY_USER"
                  printf "REGISTRY_PASSWORD=%s\\n" "$REGISTRY_PASSWORD"
                } > "$envfile"
                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\
                  php-image-deploy.sh "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-image-deploy.sh"
                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\
                  "$envfile" "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-deploy.env"
                ssh -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\
                  "${REMOTE_USER}@${DEPLOY_HOST}" \\
                  'chmod +x /tmp/php-image-deploy.sh && set -a && . /tmp/php-deploy.env && set +a && /tmp/php-image-deploy.sh; ec=$?; rm -f /tmp/php-deploy.env; exit $ec'
            \'\'\''''

# Simpler approach: insert before scp of deploy script
marker = 'scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\\n                  php-image-deploy.sh'
if "docker-compose.tpl.yaml" not in g[g.find("php-image-deploy.sh"):g.find("php-image-deploy.sh")+800]:
    # writeFile compose before withCredentials block ends - inject after writeFile image-deploy
    if "libraryResource('php/image-deploy.sh')" in g or 'libraryResource("php/image-deploy.sh")' in g:
        g = g.replace(
            "writeFile file: 'php-image-deploy.sh', text: remoteScript\n    sh 'chmod +x php-image-deploy.sh'",
            "writeFile file: 'php-image-deploy.sh', text: remoteScript\n"
            "    sh 'chmod +x php-image-deploy.sh'\n"
            "    try {\n"
            "        writeFile file: 'docker-compose.tpl.yaml', text: libraryResource('php/docker-compose.tpl.yaml')\n"
            "    } catch (Throwable t) {\n"
            "        writeFile file: 'docker-compose.tpl.yaml', text: libraryResource('vega-server/docker/8.5-fpm/docker-compose.tpl.yaml')\n"
            "    }",
        )
        print("added compose writeFile")
    # scp compose
    g = g.replace(
        'scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\\n'
        '                  php-image-deploy.sh "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-image-deploy.sh"',
        'scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\\n'
        '                  php-image-deploy.sh "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/php-image-deploy.sh"\n'
        '                scp -i "$SSH_KEY" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes \\\n'
        '                  docker-compose.tpl.yaml "${REMOTE_USER}@${DEPLOY_HOST}:/tmp/docker-compose.tpl.yaml"',
    )
    print("added compose scp")

# envfile extras
if 'HOST_GATEWAY' not in g[g.find('printf "IMAGE='):g.find('php-image-deploy.sh')]:
    g = g.replace(
        'printf "REGISTRY_PASSWORD=%s\\n" "$REGISTRY_PASSWORD"\n'
        '                } > "$envfile"',
        'printf "REGISTRY_PASSWORD=%s\\n" "$REGISTRY_PASSWORD"\n'
        '                  printf "REGISTRY_HOST=%s\\n" "${REGISTRY_HOST:-moyoung-cn-guangzhou.cr.volces.com}"\n'
        '                  printf "HOST_GATEWAY=%s\\n" "${HOST_GATEWAY:-}"\n'
        '                  printf "LEGACY_CONTAINERS=%s\\n" "${LEGACY_CONTAINERS:-}"\n'
        '                  printf "ALLOW_NO_ROLLBACK=%s\\n" "${ALLOW_NO_ROLLBACK:-0}"\n'
        '                  printf "COMPOSE_TEMPLATE=%s\\n" "/tmp/docker-compose.tpl.yaml"\n'
        '                } > "$envfile"',
    )
    print("added envfile fields")

# withEnv add HOST_GATEWAY etc from d / cfg via env set earlier
# In verify stage set from cfg; in runPhpImageDeploy read d.hostGateway
# Add to withEnv list near DEPLOY_HOST
if '"HOST_GATEWAY=' not in g:
    # add vars extraction in runPhpImageDeploy
    if "def healthPath =" in g or "def healthHost =" in g:
        pass
    # inject after def publishPort or similar in runPhpImageDeploy
    needle = "def imagePlatform = (d.imagePlatform ?: '').toString().trim()"
    if needle in g and "hostGateway" not in g[g.find("def runPhpImageDeploy"):g.find("def runPhpImageDeploy")+2500]:
        g = g.replace(
            needle,
            needle + "\n"
            "    def hostGateway = (d.hostGateway ?: env.CD_HOST_GATEWAY ?: '').toString().trim()\n"
            "    def legacyContainers = (d.legacyContainers ?: env.CD_LEGACY_CONTAINERS ?: '').toString().trim()\n"
            "    def allowNoRollback = (d.allowNoRollbackFirstRun == true || d.allowNoRollbackFirstRun?.toString() == 'true' || env.CD_ALLOW_NO_ROLLBACK == 'true') ? '1' : '0'\n"
            "    def registryHost = (d.registryHost ?: env.CD_REGISTRY_HOST ?: 'moyoung-cn-guangzhou.cr.volces.com').toString().trim()",
        )
        print("added deploy var extracts")
    g = g.replace(
        '"DEPLOY_HOST=${host}",\n',
        '"DEPLOY_HOST=${host}",\n'
        '            "HOST_GATEWAY=${hostGateway}",\n'
        '            "LEGACY_CONTAINERS=${legacyContainers}",\n'
        '            "ALLOW_NO_ROLLBACK=${allowNoRollback}",\n'
        '            "REGISTRY_HOST=${registryHost}",\n',
    )
    print("added withEnv host gateway")

# verify stage: export from cfg
if "CD_HOST_GATEWAY" not in g:
    g = g.replace(
        "env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()",
        "env.CD_RUNTIME_IMAGE = (runtimeImage ?: '').toString()\n"
        "                        env.CD_HOST_GATEWAY = firstText(cfg.hostGateway, '')\n"
        "                        env.CD_LEGACY_CONTAINERS = firstText(cfg.legacyContainers, '')\n"
        "                        env.CD_ALLOW_NO_ROLLBACK = (cfg.allowNoRollbackFirstRun == true || cfg.allowNoRollbackFirstRun?.toString() == 'true') ? 'true' : 'false'",
    )
    print("added cfg exports")

# pass hostGateway in prod deploy map calls - optional if env works

sftp = c.open_sftp()
with sftp.file("/tmp/phpCd.r18d", "w") as f:
    f.write(g)
sftp.close()
_, o, e = c.exec_command(
    "docker cp /tmp/phpCd.r18d jenkins:/tmp/phpCd.r18d && "
    "docker exec -u root jenkins bash -lc '"
    "cp /tmp/phpCd.r18d /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy && "
    "cd /var/jenkins_home/jenkins-library-mirror && "
    "git add vars/phpCdPipeline.groovy && "
    "git -c user.email=r18@local -c user.name=r18 commit -m \"r18d: scp compose template + hostGateway/legacy env\" && "
    "git log -1 --oneline'",
    timeout=60,
)
print(o.read().decode())
print(e.read().decode()[:500])
c.close()
