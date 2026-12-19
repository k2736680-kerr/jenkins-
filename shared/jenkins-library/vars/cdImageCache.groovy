// 任务级镜像指纹索引（第二阶段方式 A）。
// 持久化：controller 任务目录 <jobRoot>/image-cache.json。
// 通过 Jenkins RootPath（FilePath remoting）读写，不嵌套 node('built-in')，也不依赖 copyArtifacts 插件。

def call(Map opts = [:]) {
    return load(opts)
}

def load(Map opts = [:]) {
    def data = emptyCache()
    def path = cacheRelPath()
    if (!path) {
        echo '[image-cache] JOB_NAME 为空，跳过读取'
        return data
    }
    try {
        def raw = readOnMaster(path)
        if (!raw?.trim()) {
            echo "[image-cache] no file yet (${path})"
            return data
        }
        def parsed = new groovy.json.JsonSlurperClassic().parseText(raw)
        if (parsed instanceof Map) {
            data.version = parsed.version ?: 1
            if (parsed.entries instanceof Map) {
                parsed.entries.each { k, v -> data.entries[k.toString()] = v }
            }
        }
        echo "[image-cache] loaded entries=${data.entries.size()} from ${path}"
    } catch (Exception e) {
        echo "WARN: 读取 image-cache.json 失败：${e.message}"
    }
    return data
}

def record(Map img, Map plan, Map opts = [:]) {
    def hash = (plan?.sourceHash ?: env.CD_SOURCE_HASH ?: '').toString().trim()
    if (!hash || plan?.forceBuild) {
        return
    }
    def shortSha = (plan.reusedShortSha ?: plan.shortSha ?: env.GIT_SHA ?: '').toString().trim()
    if (shortSha.length() > 7) {
        shortSha = shortSha.substring(0, 7)
    }
    def images = [:]
    def test = img.envs.test
    def prod = img.envs.prod
    putImage(images, test.imageRepo, test.arch, plan.testImage)
    if (plan.buildProdArch && plan.prodImage) {
        putImage(images, prod.imageRepo, prod.arch, plan.prodImage)
    }
    if (plan.needOther && plan.otherImage) {
        putImage(images, test.imageRepo, plan.otherArch, plan.otherImage)
    }
    (plan.extras ?: []).each { item ->
        putImage(images, item.spec.imageRepo, test.arch, item.testImage)
        if (plan.buildProdArch) {
            def repo = item.spec.prodImageRepo ?: item.spec.imageRepo
            putImage(images, repo, prod.arch, item.prodImage)
        }
    }
    if (!images) {
        return
    }

    def path = cacheRelPath()
    if (!path) {
        echo 'WARN: 无法定位任务目录，跳过写入 image-cache.json'
        return
    }
    def data = emptyCache()
    try {
        def curRaw = readOnMaster(path)
        if (curRaw?.trim()) {
            def cur = new groovy.json.JsonSlurperClassic().parseText(curRaw)
            if (cur instanceof Map && cur.entries instanceof Map) {
                data.version = cur.version ?: 1
                cur.entries.each { k, v -> data.entries[k.toString()] = v }
            }
        }
    } catch (ignored) {
    }
    data.entries[hash] = [
        shortSha: shortSha,
        updated : new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone('UTC')),
        images  : images,
    ]
    if (data.entries.size() > 200) {
        def sorted = data.entries.entrySet().toList().sort { a, b ->
            def ua = (a.value instanceof Map) ? (a.value.updated ?: '') : ''
            def ub = (b.value instanceof Map) ? (b.value.updated ?: '') : ''
            return ua <=> ub
        }
        while (sorted.size() > 200) {
            data.entries.remove(sorted.remove(0).key)
        }
    }
    def json = groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(data))
    try {
        writeOnMaster(path, json)
        echo "[image-cache] wrote ${path} hash=${hash} shortSha=${shortSha} keys=${images.size()} entries=${data.entries.size()}"
    } catch (Exception e) {
        echo "WARN: 写入 image-cache.json 失败：${e.message}"
    }
}

def emptyCache() {
    return [version: 1, entries: [:]]
}

def putImage(Map images, String repo, String arch, String image) {
    if (!repo || !arch || !image) {
        return
    }
    images["${repo}|${arch}".toString()] = image.toString()
}

/** 相对 JENKINS_HOME：jobs/a/jobs/b/image-cache.json */
def cacheRelPath() {
    def name = (env.JOB_FULL_NAME ?: env.JOB_NAME ?: '').toString()
    if (!name) {
        return ''
    }
    def parts = name.split('/').toList()
    return parts.collect { "jobs/${it}" }.join('/') + '/image-cache.json'
}

@NonCPS
String readOnMaster(String relPath) {
    def root = Jenkins.get().getRootPath()
    if (root == null) {
        return ''
    }
    def f = root.child(relPath)
    if (!f.exists()) {
        return ''
    }
    return f.readToString()
}

@NonCPS
void writeOnMaster(String relPath, String text) {
    def root = Jenkins.get().getRootPath()
    if (root == null) {
        throw new IllegalStateException('Jenkins RootPath is null')
    }
    def f = root.child(relPath)
    f.getParent().mkdirs()
    f.write(text, 'UTF-8')
}
