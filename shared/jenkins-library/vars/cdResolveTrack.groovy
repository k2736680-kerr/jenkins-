// 根据 ENV + BRANCH 决定 CD_TRACK，并校验分支规则。
//
// 规则（2026-12-08）：
//   ENV=test → 测试服轨道；BRANCH 不能是 prodBranch
//   ENV=prod → 正式服轨道；BRANCH 强制为 prodBranch；仍先测后正
//   ENV 空   → 兼容旧触发：按分支名是否等于 prodBranch / testBranch 推断
//
// 返回 Map：track / branch / envLabel / fatal（非空则应 error 或 NOT_BUILT）

def call(Map cfg = [:]) {
    def testBranch = (cfg.testBranch ?: 'test').toString().trim()
    def prodBranch = (cfg.prodBranch ?: 'main').toString().trim()
    def enableProd = cfg.containsKey('enableProd')
        ? !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
        : true
    def rawEnv = (cfg.env ?: params['ENV'] ?: '').toString().trim().toLowerCase()
    if (rawEnv in ['测试服', 'test', 'testing']) {
        rawEnv = 'test'
    } else if (rawEnv in ['正式服', 'prod', 'production', '正式']) {
        rawEnv = 'prod'
    } else if (!(rawEnv in ['test', 'prod'])) {
        rawEnv = ''
    }
    def branch = (cfg.branch ?: params['BRANCH'] ?: cfg.fallbackBranch ?: testBranch).toString().trim()
    if (!branch) {
        branch = testBranch
    }

    def out = [track: '', branch: branch, envLabel: '', fatal: '', notBuilt: false]

    if (rawEnv == 'prod') {
        if (!enableProd) {
            out.notBuilt = true
            out.fatal = "enableProd=false：本任务只发测试服，不能选正式服"
            return out
        }
        out.track = 'prod'
        out.branch = prodBranch
        out.envLabel = '正式分支'
        return out
    }

    if (rawEnv == 'test') {
        if (branch == prodBranch) {
            out.fatal = "测试服不能选主分支 ${prodBranch}。请选其他分支，或改选正式服"
            return out
        }
        out.track = 'test'
        out.branch = branch
        out.envLabel = '测试'
        return out
    }

    // 兼容：未传 ENV 时按分支名推断
    if (branch == prodBranch) {
        if (!enableProd) {
            out.notBuilt = true
            out.fatal = "enableProd=false：本任务只发测试服，${branch} 不处理"
            return out
        }
        out.track = 'prod'
        out.envLabel = '正式分支'
        return out
    }
    if (branch == testBranch) {
        out.track = 'test'
        out.envLabel = '测试'
        return out
    }
    // 无 ENV 的旧触发不允许随便分支；有 ENV=test 时已在上面放行
    out.fatal = "请选环境（测试服/正式服）。未传 ENV 时分支须为 ${testBranch} 或 ${prodBranch}，当前=${branch}"
    return out
}
