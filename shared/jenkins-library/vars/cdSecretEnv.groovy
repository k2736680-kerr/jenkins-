// 把 Jenkins Credentials（Secret text）安全注入到目标机 .env 或 config.yaml 配置文件。
// - .env 写法：secretEnv: [DB_PASSWORD: 'demo-prod-db-password']
// - YAML 写法：secretYaml: [file: 'config.yaml', keys: ['database.password': 'demo-prod-db-password']]
//   （或直接在顶层写 secretYaml: ['database.password': 'demo-prod-db-password']，默认文件为 <stackDir>/config.yaml）
// - Jenkins 用 withCredentials 读取后全程 set +x，以纯 ASCII KEY:BASE64 流经 stdin 传给目标机 Python 脚本原地原子替换（chmod 600）。
// - 原始 Secret 不落 Jenkins 工作区磁盘，也不落目标机临时磁盘；构建节点无需 python3；脚本运行完毕即清理。

def call(Map opts) {
    return inject(opts)
}

@NonCPS
def normalize(Object raw, String fileType = 'env') {
    def out = new LinkedHashMap<String, String>()
    if (raw == null) {
        return out
    }
    if (!(raw instanceof Map)) {
        throw new IllegalArgumentException("secret 配置必须是 Map（格式：[KEY: 'credential-id']）")
    }
    def keyRe = (fileType == 'yaml') ? /^[A-Za-z0-9_-]+(\.[A-Za-z0-9_-]+)*$/ : /^[A-Za-z_][A-Za-z0-9_]*$/
    def keys = (raw as Map).keySet().collect { it.toString().trim() }.sort()
    for (String k : keys) {
        if (!(k ==~ keyRe)) {
            throw new IllegalArgumentException("secret 变量/路径名不合法（${fileType}）：${k}")
        }
        def rawVal = (raw as Map)[k]
        def credId = (rawVal == null ? '' : rawVal.toString().trim())
        if (!credId) {
            throw new IllegalArgumentException("secret.${k} 缺少 Jenkins 凭据 ID")
        }
        out[k] = credId
    }
    return out
}

@NonCPS
def normalizeYaml(Object raw) {
    if (raw == null) {
        return [:]
    }
    if (!(raw instanceof Map)) {
        throw new IllegalArgumentException('secretYaml 必须是 Map')
    }
    def m = raw as Map
    if (m.containsKey('keys') && m.keys instanceof Map) {
        def file = (m.file ?: 'config.yaml').toString().trim()
        return [file: file, keys: normalize(m.keys, 'yaml')]
    }
    return [file: 'config.yaml', keys: normalize(m, 'yaml')]
}

@NonCPS
def merge(Map... maps) {
    def merged = new LinkedHashMap<String, String>()
    for (Map m : maps) {
        if (m instanceof Map) {
            m.each { k, v ->
                if (v == null || v.toString().trim() == '') {
                    merged.remove(k.toString().trim())
                } else {
                    merged[k.toString().trim()] = v.toString().trim()
                }
            }
        }
    }
    return normalize(merged, 'env')
}

@NonCPS
def mergeYaml(Map topRaw, Map envRaw) {
    def a = normalizeYaml(topRaw)
    def b = normalizeYaml(envRaw)
    if (!a && !b) {
        return [:]
    }
    def file = (b?.file ?: a?.file ?: 'config.yaml').toString().trim()
    def keys = new LinkedHashMap<String, String>()
    if (a?.keys instanceof Map) {
        keys.putAll(a.keys as Map)
    }
    if (b?.keys instanceof Map) {
        (b.keys as Map).each { k, v ->
            if (v == null || v.toString().trim() == '') {
                keys.remove(k.toString())
            } else {
                keys[k.toString()] = v.toString()
            }
        }
    }
    return keys.isEmpty() ? [:] : [file: file, keys: normalize(keys, 'yaml')]
}

def inject(Map opts) {
    def fileType = (opts.fileType ?: 'env').toString().trim()
    if (!(fileType in ['env', 'yaml'])) {
        error("不支持的 fileType：${fileType}（仅支持 env / yaml）")
    }
    def secretMap = normalize(opts.secretEnv, fileType)
    if (secretMap.isEmpty()) {
        return
    }
    def envFile = (opts.envFile ?: '').toString().trim()
    if (!envFile) {
        error("配置了 secret（${fileType}），但目标环境缺少配置文件路径")
    }
    def host = (opts.host ?: '').toString().trim()
    def sshPort = (opts.sshPort ?: '22').toString().trim()
    def sshUser = (opts.sshUser ?: 'deploy').toString().trim()
    def sshCredential = (opts.sshCredential ?: '').toString().trim()
    def backupDir = (opts.backupDir ?: '').toString().trim()
    if (!host || !sshCredential) {
        error('secret 注入缺少 host / sshCredential')
    }

    def keys = secretMap.keySet().toList()
    def bindings = [sshUserPrivateKey(credentialsId: sshCredential, keyFileVariable: 'SSH_KEY', usernameVariable: 'SSH_CRED_USER')]
    keys.eachWithIndex { k, idx ->
        bindings << string(credentialsId: secretMap[k], variable: "CD_SEC_${idx}")
    }

    def scriptText = libraryResource('scripts/inject-env-secrets.py')
    def helperDir = ".secret-inject-${env.BUILD_NUMBER ?: '0'}"
    writeFile file: "${helperDir}/inject-env-secrets.py", text: scriptText
    try {
        withCredentials(bindings) {
            withEnv([
                "SEC_HOST=${host}",
                "SEC_PORT=${sshPort}",
                "SEC_USER=${sshUser}",
                "SEC_ENV_FILE=${envFile}",
                "SEC_FILE_TYPE=${fileType}",
                "SEC_BACKUP_DIR=${backupDir}",
                "SEC_KEYS=${keys.join(',')}",
                "SEC_HELPER=${helperDir}/inject-env-secrets.py",
            ]) {
                sh '''#!/bin/bash
set +x
set -euo pipefail
SSH_OPTS="-i $SSH_KEY -p $SEC_PORT -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20"
REMOTE="${SEC_USER}@${SEC_HOST}"
RD=$(ssh $SSH_OPTS "$REMOTE" 'mktemp -d /tmp/sec-inject.XXXXXX')
cleanup() {
  ssh $SSH_OPTS "$REMOTE" "rm -rf '$RD'" >/dev/null 2>&1 || true
}
trap cleanup EXIT
scp -i "$SSH_KEY" -P "$SEC_PORT" -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes -o ConnectTimeout=20 \
  "$SEC_HELPER" "$REMOTE:$RD/inject-env-secrets.py" >/dev/null

# 使用 bash 内建 + base64 发送纯 ASCII 的 KEY:BASE64 行（构建节点无需 python3，无转义问题）
{
  IFS=',' read -r -a _sec_keys <<< "$SEC_KEYS" || true
  idx=0
  for k in "${_sec_keys[@]}"; do
    [ -n "$k" ] || continue
    var="CD_SEC_${idx}"
    val_b64="$(printf '%s' "${!var}" | base64 | tr -d '[:space:]')"
    printf '%s:%s' "$k" "$val_b64"
    echo
    idx=$((idx + 1))
  done
} | ssh $SSH_OPTS "$REMOTE" \
  "command -v python3 >/dev/null 2>&1 || { echo '[secret-env][ERROR] 目标机缺少 python3' >&2; exit 1; }; python3 '$RD/inject-env-secrets.py' --env-file '$SEC_ENV_FILE' --secrets-file - --format b64 --file-type '$SEC_FILE_TYPE' ${SEC_BACKUP_DIR:+--backup-dir '$SEC_BACKUP_DIR'}"
'''
            }
        }
    } finally {
        sh "rm -rf '${helperDir}'"
    }
}

def injectYaml(Map opts) {
    def spec = normalizeYaml(opts.secretYaml)
    if (!spec || !(spec.keys instanceof Map) || spec.keys.isEmpty()) {
        return
    }
    def rawFile = spec.file.toString().trim()
    def fullPath = rawFile.startsWith('/') ? rawFile : "${opts.stackDir}/${rawFile}"
    inject(
        secretEnv    : spec.keys,
        fileType     : 'yaml',
        envFile      : fullPath,
        host         : opts.host,
        sshPort      : opts.sshPort ?: '22',
        sshUser      : opts.sshUser ?: 'deploy',
        sshCredential: opts.sshCredential,
        backupDir    : opts.backupDir ?: "${opts.stackDir}/.archive/config",
    )
}
