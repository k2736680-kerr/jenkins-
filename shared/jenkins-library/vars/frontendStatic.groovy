// frontendCdPipeline 的静态站部署方式：npm 构建（docker 里）→ 上传到对象存储（Cloudflare R2 / 火山 TOS）→ 校验入口文件。
// 项目业务仓需有 scripts/deploy_static.py（由 STORAGE_* 环境变量驱动）。
//
// 用法：
//   frontendCdPipeline(projectName: 'activity-web', repo: '...', prodBranch: 'master', prodTarget: 'Volcengine TOS（ad-activity）',
//       provider: frontendStatic(
//           verify : [nodeImage: 'node:22-alpine', testCmd: 'npm test', buildCmd: 'npm run build', outDir: 'dist',
//                     env: [test: [VITE_X: 'https://…'], prod: [VITE_X: 'https://…']],
//                     expectEnv: [prod: [VITE_X: 'https://…']],
//                     httpsEnv: [test: ['VITE_X']],
//                     mustContain: [prod: ['…']], mustNotContain: [test: ['…'], prod: ['…']],
//                     extra: [[image: 'python:3.11-slim', cmd: 'python -m unittest …']]],
//           storage: [test: [credentialId: '…', provider: 'Cloudflare R2', endpoint: '…', region: 'auto', bucket: '…',
//                            keyPrefix: '', addressing: 'path', publicUrl: '…'],
//                     prod: [ … ]],
//           check  : [objectVerify: [prod: 'from scripts.deploy_static import verify_index_object; verify_index_object()'],
//                     cdn: [test: [retries: 10, sleep: 3, strict: true], prod: [retries: 6, sleep: 5, strict: false]],
//                     smoke: [prod: '/activity-center?activity_id=1']]))

def call(Map p) {
    def verifyCfg = (p.verify instanceof Map) ? p.verify : null
    def storage = (p.storage instanceof Map) ? p.storage : [:]
    def checkCfg = (p.check instanceof Map) ? p.check : [:]
    def outDir = (verifyCfg?.outDir ?: 'dist').toString()
    def deployCmd = (p.deployCmd ?: 'python scripts/deploy_static.py').toString()
    def deployImage = (p.deployImage ?: 'python:3.11-slim').toString()

    return [
        verify: verifyCfg ? { Map c ->
            def track = env.CD_TRACK
            def lines = ['set -eu', 'echo "Node: $(node -v), npm: $(npm -v)"', 'npm ci --no-audit --no-fund']
            if (verifyCfg.testCmd) {
                lines << verifyCfg.testCmd.toString()
            }
            ((verifyCfg.expectEnv ?: [:])[track] ?: [:]).each { k, want ->
                lines << "actual=\"\${${k}%/}\"; [ \"\$actual\" = ${q(want)} ] || { echo \"ERROR: ${k} 必须为 ${want}\" >&2; exit 1; }".toString()
            }
            ((verifyCfg.httpsEnv ?: [:])[track] ?: []).each { k ->
                lines << "case \"\$${k}\" in https://*) ;; *) echo \"ERROR: ${k} 必须为 HTTPS 地址\" >&2; exit 1 ;; esac".toString()
            }
            lines << (verifyCfg.buildCmd ?: 'npm run build').toString()
            ((verifyCfg.mustNotContain ?: [:])[track] ?: []).each { s ->
                lines << "if grep -r -q ${q(s)} ${outDir}; then echo \"ERROR: 构建产物包含不该出现的内容：${s}\" >&2; exit 1; fi".toString()
            }
            ((verifyCfg.mustContain ?: [:])[track] ?: []).each { s ->
                lines << "if ! grep -r -q ${q(s)} ${outDir}; then echo \"ERROR: 构建产物缺少：${s}\" >&2; exit 1; fi".toString()
            }
            writeFile file: '.ci-verify.sh', text: lines.join('\n') + '\n'
            def envMap = (verifyCfg.env ?: [:])[track] ?: [:]
            def envList = envMap.collect { k, v -> "${k}=${v}".toString() }
            ensureImage(verifyCfg.nodeImage.toString())
            withEnv(envList + ["CD_TRACK=${track}", "NODE_IMAGE=${verifyCfg.nodeImage}", "PASS_ENV=${envMap.keySet().join(' ')}"]) {
                sh '''#!/bin/bash
set -euo pipefail
ENVS=""
for k in $PASS_ENV CD_TRACK; do ENVS="$ENVS -e $k"; done
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/tmp -e npm_config_cache=/tmp/.npm $ENVS \
  -v "$PWD:/work" -w /work "$NODE_IMAGE" sh /work/.ci-verify.sh
'''
            }
            for (def ex : (verifyCfg.extra ?: [])) {
                ensureImage(ex.image.toString())
                withEnv(["EXTRA_IMAGE=${ex.image}", "EXTRA_CMD=${ex.cmd}"]) {
                    sh '''#!/bin/bash
set -euo pipefail
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/tmp -v "$PWD:/work" -w /work "$EXTRA_IMAGE" bash -euo pipefail -c "$EXTRA_CMD"
'''
                }
            }
        } : null,
        deploy: { Map c ->
            def track = env.CD_TRACK
            def s = storage[track]
            if (!s) {
                error("frontendStatic：没有配置 ${track} 的 storage")
            }
            ensureImage(deployImage)
            withCredentials([usernamePassword(credentialsId: s.credentialId.toString(),
                                              usernameVariable: 'STORAGE_ACCESS_KEY_ID', passwordVariable: 'STORAGE_SECRET_ACCESS_KEY')]) {
                withEnv(storageEnv(s) + ["DEPLOY_IMAGE=${deployImage}", "DEPLOY_CMD=${deployCmd}"]) {
                    sh '''#!/bin/bash
set -euo pipefail
for var in STORAGE_ACCESS_KEY_ID STORAGE_SECRET_ACCESS_KEY STORAGE_ENDPOINT STORAGE_REGION STORAGE_BUCKET STORAGE_PUBLIC_URL; do
    if [[ -z "${!var:-}" ]]; then echo "ERROR: 缺少必要变量 ${var}" >&2; exit 1; fi
done
if [[ "$STORAGE_PUBLIC_URL" != https://* ]]; then echo "ERROR: STORAGE_PUBLIC_URL 必须为 HTTPS 地址" >&2; exit 1; fi
if [[ -n "${STORAGE_KEY_PREFIX:-}" ]]; then echo "ERROR: 根目录部署要求 STORAGE_KEY_PREFIX 为空" >&2; exit 1; fi
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/tmp \
  -e STORAGE_PROVIDER -e STORAGE_ACCESS_KEY_ID -e STORAGE_SECRET_ACCESS_KEY -e STORAGE_ENDPOINT -e STORAGE_REGION \
  -e STORAGE_BUCKET -e STORAGE_KEY_PREFIX -e STORAGE_ADDRESSING_STYLE -e STORAGE_PUBLIC_URL \
  -v "$PWD:/work" -w /work "$DEPLOY_IMAGE" bash -euo pipefail -c '
    python -m pip install --quiet --no-cache-dir --disable-pip-version-check --target /tmp/pylib boto3
    PYTHONPATH=/work:/tmp/pylib '"$DEPLOY_CMD"'
  '
'''
                }
            }
            env.CD_DESC_EXTRA = "部署到 ${s.bucket}（${s.provider}）"
        },
        check: { Map c ->
            def track = env.CD_TRACK
            def s = storage[track]
            def cdn = ((checkCfg.cdn ?: [:])[track] ?: [retries: 6, sleep: 5, strict: false])
            def objectVerify = (checkCfg.objectVerify ?: [:])[track]
            def smoke = (checkCfg.smoke ?: [:])[track]
            if (objectVerify) {
                ensureImage(deployImage)
                withCredentials([usernamePassword(credentialsId: s.credentialId.toString(),
                                                  usernameVariable: 'STORAGE_ACCESS_KEY_ID', passwordVariable: 'STORAGE_SECRET_ACCESS_KEY')]) {
                    withEnv(storageEnv(s) + ["DEPLOY_IMAGE=${deployImage}", "VERIFY_PY=${objectVerify}"]) {
                        sh '''#!/bin/bash
set -euo pipefail
docker run --rm -u "$(id -u):$(id -g)" -e HOME=/tmp \
  -e STORAGE_ACCESS_KEY_ID -e STORAGE_SECRET_ACCESS_KEY -e STORAGE_ENDPOINT -e STORAGE_REGION -e STORAGE_BUCKET \
  -e STORAGE_KEY_PREFIX -e STORAGE_ADDRESSING_STYLE -v "$PWD:/work" -w /work "$DEPLOY_IMAGE" bash -euo pipefail -c '
    python -m pip install --quiet --no-cache-dir --disable-pip-version-check --target /tmp/pylib boto3
    PYTHONPATH=/work:/tmp/pylib python -c "$VERIFY_PY"
  '
'''
                    }
                }
            }
            withEnv(["STORAGE_PUBLIC_URL=${s.publicUrl}", "CDN_RETRIES=${cdn.retries}", "CDN_SLEEP=${cdn.sleep}",
                     "CDN_STRICT=${cdn.strict}", "OUT_DIR=${outDir}", "SMOKE_PATH=${smoke ?: ''}"]) {
                sh '''#!/bin/bash
set -euo pipefail
public_url="${STORAGE_PUBLIC_URL%/}"
fresh=0
for attempt in $(seq 1 "$CDN_RETRIES"); do
    if curl -fsSL --max-time 20 "$public_url/index.html" --output /tmp/static-index.$$ && cmp --silent "$OUT_DIR/index.html" /tmp/static-index.$$; then
        echo "入口已与本次构建一致（第 ${attempt} 次检查）"
        fresh=1
        break
    fi
    sleep "$CDN_SLEEP"
done
rm -f /tmp/static-index.$$
if [[ "$fresh" != "1" ]]; then
    if [[ "$CDN_STRICT" == "true" ]]; then
        echo "ERROR: ${public_url}/index.html 与 $OUT_DIR/index.html 不一致" >&2
        exit 1
    fi
    echo "WARN: ${public_url}/index.html 仍与 $OUT_DIR/index.html 不一致，可能需要刷新 CDN"
fi
if [[ -n "$SMOKE_PATH" ]]; then
    status=$(curl -sSL --max-time 20 -o /dev/null -w '%{http_code}' "$public_url$SMOKE_PATH" || true)
    if [[ "$status" != "200" ]]; then
        echo "WARN: 冒烟路径 $SMOKE_PATH 返回 HTTP ${status:-unknown}"
    else
        echo "冒烟路径 $SMOKE_PATH 通过（HTTP 200）"
    fi
fi
echo "DEPLOY_OK"
'''
            }
        },
    ]
}

def ensureImage(String imageName) {
    withEnv(["TARGET_IMAGE=${imageName}"]) {
        sh '''#!/bin/bash
set -euo pipefail
if docker image inspect "$TARGET_IMAGE" >/dev/null 2>&1; then
    echo "image ready: $TARGET_IMAGE"
    exit 0
fi
for mirror in "docker.m.daocloud.io/library/${TARGET_IMAGE}" "docker.m.daocloud.io/${TARGET_IMAGE}"; do
    echo "pull mirror: $mirror"
    if docker pull "$mirror"; then
        docker tag "$mirror" "$TARGET_IMAGE"
        exit 0
    fi
done
echo "pull direct: $TARGET_IMAGE"
if docker pull "$TARGET_IMAGE"; then
    exit 0
fi
echo "ERROR: 无法拉取镜像 $TARGET_IMAGE" >&2
exit 1
'''
    }
}

@NonCPS
def storageEnv(Map s) {
    return [
        "STORAGE_PROVIDER=${s.provider ?: ''}",
        "STORAGE_ENDPOINT=${s.endpoint ?: ''}",
        "STORAGE_REGION=${s.region ?: ''}",
        "STORAGE_BUCKET=${s.bucket ?: ''}",
        "STORAGE_KEY_PREFIX=${s.keyPrefix ?: ''}",
        "STORAGE_ADDRESSING_STYLE=${s.addressing ?: 'path'}",
        "STORAGE_PUBLIC_URL=${s.publicUrl ?: ''}",
    ].collect { it.toString() }
}

@NonCPS
def q(Object v) {
    return "'" + (v ?: '').toString().replace("'", "'\\''") + "'"
}
