// 固定动作参数：所有发布任务共用，放在参数最前面。goParams / phpParams / nextjsParams 已自动带上。
//   ACTION  默认「发布」走原来的发布流程（webhook 触发也是它）；其余见 opsAction
//   LINES   查看日志的行数

def releaseName() {
    return '发布'
}

def actions() {
    return [
        releaseName(),
        '测试环境·查看日志', '测试环境·健康检查', '测试环境·重启',
        '生产环境·查看日志', '生产环境·健康检查', '生产环境·重启',
    ]
}

/** 旧叫法，只为兼容仍带旧 ACTION 值的任务，不再出现在参数页。 */
def legacyActions() {
    return ['测试服·查看日志', '测试服·健康检查', '测试服·重启', '正式服·查看日志', '正式服·健康检查', '正式服·重启']
}

def call(Map cfg = [:]) {
    return [
        choice(name: 'ACTION', choices: actions(),
            description: '发布=原来的发布流程（选下面的分支）；其余是固定动作，不改代码。生产环境·重启 要项目管理员确认'),
        choice(name: 'LINES', choices: ['200', '500', '1000'], description: '查看日志的行数'),
    ]
}
