// 根据 ENV + BRANCH 决定 CD_TRACK，并校验分支规则。
//
// 规则（2026-12-08）：
//   ENV=test → 测试发布；BRANCH 不能是 prodBranch
//   ENV=prod → 生产发布；BRANCH 强制为 prodBranch；仍先部署测试环境、再发布审批
//   ENV 非空但不在白名单（如 abc）→ fatal，不回落推断
//   ENV 空   → 兼容旧触发：按分支名是否等于 prodBranch / testBranch 推断
//
// 返回 Map：track / branch / envLabel / fatal（非空则应 error 或 NOT_BUILT）

def call(Map cfg = [:]) {
    def testBranch = (cfg.testBranch ?: 'test').toString().trim()
    def prodBranch = (cfg.prodBranch ?: 'main').toString().trim()
    def enableProd = cfg.containsKey('enableProd')
        ? !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
        : true
    def rawEnvInput = (cfg.env ?: params['ENV'] ?: '').toString().trim()
    def rawEnv = rawEnvInput.toLowerCase()
    def out = [track: '', branch: '', envLabel: '', fatal: '', notBuilt: false]
    if (rawEnv in ['测试环境', '测试服', 'test', 'testing']) {
        rawEnv = 'test'
    } else if (rawEnv in ['生产环境', '正式服', '正式环境', '正式', 'prod', 'production']) {
        rawEnv = 'prod'
    } else if (rawEnv) {
        // 非空但认不出来：不再静默回落到按分支推断（Issue #3）
        out.fatal = "发布环境参数错误：${rawEnvInput}，只能选测试环境或生产环境"
        return out
    }
    def branch = (cfg.branch ?: params['BRANCH'] ?: cfg.fallbackBranch ?: testBranch).toString().trim()
    if (!branch) {
        branch = testBranch
    }

    out.branch = branch

    if (rawEnv == 'prod') {
        if (!enableProd) {
            out.notBuilt = true
            out.fatal = "enableProd=false：本任务只发测试环境，不能选生产环境"
            return out
        }
        out.track = 'prod'
        out.branch = prodBranch
        out.envLabel = '正式分支'
        return out
    }

    if (rawEnv == 'test') {
        if (branch == prodBranch) {
            out.fatal = "测试环境不能选主分支 ${prodBranch}。请选其他分支，或改选生产环境"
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
            out.fatal = "enableProd=false：本任务只发测试环境，${branch} 不处理"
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
    out.fatal = "请选发布环境（测试环境/生产环境）。未传 ENV 时分支须为 ${testBranch} 或 ${prodBranch}，当前=${branch}"
    return out
}
