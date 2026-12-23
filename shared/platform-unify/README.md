# 统一平台：工具与现状

2026-12-22 统一重构已在线上：共享库 mirror `master`（当前 `c9ca689`）、插件 `main`（`Ad-Quanta/jenkins-platform`）、任务已换成当前发布脚本。回退标签 `pre-platform-unify-20261222T053634Z`，任务与插件备份在 155 `/data/volumes/jenkins/backup/platform-unify-20261222T053634Z/`。

## 工具（需要 admin 凭据，用前经用户授权）

| 文件 | 作用 |
|---|---|
| `shorten.py` | 按栈生成短 Jenkinsfile，并生成等价校验任务（共享库 `cdEquiv`） |
| `jobs.py` | 批量任务：`backup` 备份 → `plan` 演练 → `apply` 替换并回读 → `refresh` 刷新参数页并跑 `DRY_RUN` → `restore` 恢复 |
| `display-and-keep.py` | 文件夹显示名与保留 20 次构建 |

任务换成新脚本后，第一次触发只刷新参数页（`cdParamsGuard` 让它以 `NOT_BUILT` 结束，不会误发布），第二次用 `DRY_RUN` 演练。

## 验收（均已通过）

| 用例 | 结论 |
|---|---|
| 主服成功、备用服失败 | UNSTABLE，描述「仅备用服：失败，待补发」，审计和通知各一次 |
| 只发备用服 | 标题 `备用服发布`，不出现「主服已发布」 |
| 审批超时 / 拒绝 / 人工停止 | 审计分别记 `TIMEOUT` / 审批拒绝 / `CANCELLED`，带审批等待时间 |
| `ENV` 缺省、空白、`prod`、非法值 | 非法值在检出前中文报错 |
| 审计三路写失败（任务目录、集中目录、归档） | 各自输出 `PROD_AUDIT_WRITE_FAILED sink=N`，构建 UNSTABLE，钉钉告警一次，其余两路仍写入，不改判部署结果 |
| `Restart from Stage` 绕过审批 | 被 `BLOCKED_RESTART_BYPASS` 拦下 |
| 审批后 digest / sha 变化 | `BLOCKED_APPROVAL_MISMATCH` |
| 无权限者点「批准发布」 | 审批弹窗列「可批准人」，页面提示「没有权限批准发布」 |
| 发布页 | 管理员有「高级选项」，普通用户没有，手工提交 `dryRun` 被拒；生产环境发布说明为空被拦 |
| `DRY_RUN` | 21 个栈任务 + 5 个 compose 任务通过；Flutter 4 个任务通过 |

## 已知遗留

- `wedata-ci` 仍在 155 构建镜像，要改需业务仓补 `Dockerfile` / compose。任务已接上 `DRY_RUN`、发布审批和 `cdStatus`。
- `dagster`、`seaweedfs` 仍是自写脚本，已接上 `DRY_RUN`、发布审批和 `cdStatus`。
- `mediation-sdk` 线上任务已改成当前参数、状态和审批叫法。业务仓 `test` 分支仍是旧脚本，当前账号不能推该仓。
- Flutter 真实 iOS 打包 / 上传没有用新脚本跑过（会上传 TestFlight 并发通知），第一次真实发布时留意；Android 已跑过一次真实测试构建。
- 审计字段 `trigger=timer|ops` 未实现：目前没有定时发布。
- 前端 `frontendStatic` 的真实上传 / CDN 校验用文件夹级凭据，未在隔离环境里跑过。
- 守卫脚本 `00-role-guard.groovy` 在下次 Jenkins 重启时第一次运行。

## 对 SRE 需求的完成情况

| 需求 | 实现 |
|---|---|
| 接入配置 5～10 字段、三层配置 | `cdCore` + `resources/cd/{company,stacks,targets}.yaml`；Flutter 9～11 个（含凭据 ID，见通用规则 25） |
| 发布参数统一为 `ENV` / `BRANCH` / `RELEASE_NOTE` | `cdParams` 统一生成（含 Flutter）；`FORCE_BUILD` / `BACKUP_ONLY` / `DRY_RUN` 只给管理员 |
| 阶段精简 | 测试环境 4 个、生产环境 6 个；PR 合并、通知、复用镜像、备用服为内部步骤 |
| 前端、compose 模板；Flutter 引用 `@master` | `frontendCdPipeline`、`composeStackPipeline`、`flutterAndroidPipeline` / `flutterIosPipeline` |
| 状态与标题 | `cdStatus` 八种状态；`#N 测试发布 · sha7` / `#N 生产发布 · sha7`；审批等待与构建耗时分开记 |
| 审批、重试、审计 | 审批绑定 sha / 目标 / 镜像 / digest；审计三路落盘并有告警 |
| 中文化与术语 | 术语表见通用规则；插件权限名为「测试环境发布」「生产环境发布」 |
| 目录显示名与保留 20 次 | 通用规则 28；URL 与内部 ID 不变 |
| 构建资源 | Controller 0 执行器；Linux 池 5 台；Windows `windows-01`～`windows-04` 在线 |
