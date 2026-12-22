// 部署阶段常换节点：把 compose / 配置目录（/ health.txt）先 stash 过去，并打包迁表资料。
// python / nextjs 用：includeHealth=true，始终 pack Bytebase。

def call(Map c, boolean includeHealth = false) {
    def includes = [c.img.envs.test.deploy.composeFile]
    def cd = c.img.envs.test.deploy.configDir
    if (cd) {
        includes << "${cd}/*"
    }
    if (includeHealth) {
        def hf = c.img.envs.test.deploy.healthFile
        if (hf) {
            includes << hf
        }
    }
    bytebaseMigration.pack(c.img.project)
    stash name: c.stashName, includes: includes.unique().join(',')
    echo "stashed deploy assets: ${includes.unique().join(', ')}"
}
