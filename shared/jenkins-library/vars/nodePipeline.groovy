// Node 验证。有 package-lock.json 时用 npm ci，否则 npm install，然后 npm test。

def call(Map cfg = [:]) {
    def merged = new LinkedHashMap(cfg)
    if (!merged.image) {
        merged.image = 'node:24'
    }
    if (!merged.testCmd) {
        merged.testCmd = 'if [ -f package-lock.json ]; then npm ci; else npm install; fi && npm test'
    }
    merged.checkMigrations = false
    merged.env = com.company.JenkinsUtils.mergeEnv(merged.env instanceof Map ? merged.env : null)
    ciPipeline(merged)
}
