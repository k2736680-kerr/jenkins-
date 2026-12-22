# 统一重构：工具、验收记录、切换步骤

> 共享库 `feat/platform-unify`（155 mirror 里）、插件 `feat/platform-unify`（`Ad-Quanta/jenkins-platform` 本地分支）、本仓 `feat/platform-unify` 三者对应同一次重构。**2026-12-22 已切换到线上**：共享库 `master` 合并提交 `849746c`，插件 `main` 合并提交 `9fcb15a`，36 个任务换成短 Jenkinsfile，插件经 `middleware/jenkins-platform` #22 发布并重启 Jenkins；备份在 155 `/data/volumes/jenkins/backup/platform-unify-20261222T053634Z/`，回滚见下文。

## 工具

| 文件 | 作用 |
|---|---|
| `shorten.py` | 把线上任务的旧脚本按栈生成短 Jenkinsfile，并生成等价校验任务（旧配置 vs 新配置合并结果逐字段比较，共享库 `cdEquiv`） |
| `jobs.py` | 切换窗口用：`backup` 备份任务和文件夹 config.xml → `plan` 演练替换 → `apply` 替换并回读比对 → `refresh` 刷新参数页并跑 `DRY_RUN` → `restore` 恢复。需要 admin 凭据，**经用户授权后才跑 `apply` / `restore`** |

## 验收结果（2026-12-22，sandbox `sandbox/platform-unify`，不碰正式机）

| # | 用例 | 结果 | 证据 |
|---|---|---|---|
| 1 | 主服成功、备用失败 | 通过 | 备用服连不上 → UNSTABLE，描述「仅备用服：失败，待补发」，审计和通知各一次 |
| 2 | 只发备用服 | 通过 | 不出现「主服已发布」，标题 `备用服发布` |
| 3 | 审批超时 | 通过 | 描述「审批超时 … 审批等待 1分0秒」，无「待审批」残留；审计 `TIMEOUT` + `RESULT`，含 `approvalWaitSec` |
| 4 | 审批拒绝 / 人工停止 / 部署失败 | 通过（部署失败为单元测试） | 弹窗 Abort → `审批拒绝`（记操作人）；停止按钮 → `人工取消`（审计 `CANCELLED`，不记审批人）；`CdStatusTest` 覆盖「发布失败」 |
| 5 | ENV 缺省 / 空白 / 测试服 / prod / abc | 通过 | `CdResolveTrackTest`；`abc` 在检出前中文报错 |
| 6 | 不写 prodBranch：Go、Python = master，PHP、Next = main | 通过 | 默认值来自 `stacks/*.yaml`，页面和执行一致（`CdConfigTest`） |
| 7 | 审计三路失败 | 通过 | 三路分别模拟（临时任务，已删除）：第 1 路（任务目录）、第 2 路（集中目录，`CD_AUDIT_DIR` 指向不可写）、第 3 路（归档 `prod-release-audit.json`）写失败，各自输出 `PROD_AUDIT_WRITE_FAILED sink=N`，构建 UNSTABLE，钉钉告警一次；其余两路仍写入，部署结果不被改判 |
| 8 | `Restart from Stage` →「部署生产」被拦 | 未实测 | 只有跑过「部署生产」的构建才能从该阶段重启，而那必须有人点过批准；代码路径 `assertApproved` → `BLOCKED_RESTART_BYPASS` 已复核。切换后第一次真实生产发布若失败，顺手验证 |
| 9 | 审批后镜像 digest / sha 变化 | 通过 | sandbox 任务 `ac-gate` 模拟审批后的 env：digest 或 sha 不一致都 `BLOCKED_APPROVAL_MISMATCH`，一致则放行 |
| 10 | 标题和描述格式 | 通过 | `#N 测试发布 · sha7` / `#N 正式发布 · sha7`，字段齐全 |
| 11 | 发布页 | 通过 | 在一次性 Jenkins（同镜像、真实插件 jpi、两个账号）里：管理员能看到高级选项，普通用户看不到且手工提交 `dryRun` 被拒；生产环境发布说明为空时前端拦截。已清理 |
| 12 | 新 Jenkinsfile 的 `DRY_RUN` | 通过 | 21 个栈任务 + 5 个 compose 任务逐个 `DRY_RUN` 通过；21 个栈任务另有 `cdEquiv` 有效配置等价校验，无意外差异。前端两个（Vercel / 静态站）在 sandbox 跑过完整流程（Vercel 测试发布成功；静态站构建验证通过，上传受文件夹级凭据限制） |
| 13 | 页面、钉钉卡片无旧术语 | 通过（代码层；切换后补扫：库错误提示 `正式环境`、插件权限名 `正式环境发布` 已改为「生产环境发布」，插件待下次发布生效） | 库、插件、init 脚本、文档里只剩兼容别名（`opsParams.legacyActions`、`cdResolveTrack` 旧 ENV 值、`prodApprovalGate` 旧阶段名） |

回滚演练：mirror 上 `master` 合并 `feat/platform-unify`（`--no-ff`）后 `git revert -m 1` 得到的树与原 `master` 完全一致（树哈希相同）；任务配置恢复用 `jobs.py restore`。

## 切换（用户确认后才做）

1. T-1 天：钉钉通知冻结发布及术语变化；窗口内无人在发布。
2. 备份：mirror 打 tag `pre-platform-unify-<UTC>`；`jobs.py backup` 导出任务和文件夹 config.xml 到 155 `/data/volumes/jenkins/backup/platform-unify-<UTC>/` 与本仓 `secrets/jobs-backup/`；备份 `plugins/martech-ops-report.jpi`、`init.groovy.d/`，记 sha256。
3. 共享库：mirror 上 `feat/platform-unify` 以 `--no-ff` 合入 `master`（署名 kerr），推 GitHub `master`（用户授权）。
4. init 脚本：放入 `prod-audit-dir.groovy`，替换 `martech-github-hook.groovy`。
5. 插件：`Ad-Quanta/jenkins-platform` 的 `feat/platform-unify` 合入 `main`（用户授权）→ 跑 `middleware/jenkins-platform` 流水线发布（会重启 Jenkins，管理员批准）→ 重启后 6 个 agent 全部在线、发布页显示新术语。
6. 任务：`jobs.py plan` 看一遍 → `jobs.py apply <备份目录>`（逐个回读比对）；Folder `displayName` 按需另设。
7. 刷新参数页：`jobs.py refresh`。每个任务第一次触发只刷新参数页（`cdParamsGuard` 让它以 NOT_BUILT 结束，**不会误发布**），第二次 `DRY_RUN=true` 演练；Flutter、seaweedfs、wedata-ci 没有演练参数，不触发。
8. 冒烟：weather-api、phact、moy-requestly 各做一次测试发布；之后本仓 `feat/platform-unify` 合入 `main`（快照与文档）。
9. 回滚（10 分钟内）：mirror `master` `git revert -m 1 <merge>` 推送（不强推）→ `jobs.py restore <备份目录>` → 恢复 jpi 和 init 脚本并重启 → 通知研发恢复发布。

## 已知遗留

- `wedata-ci` 仍在 155 上构建镜像，改规范需要业务仓补 `Dockerfile` / compose。
- `dagster` 没动。
- 已修复：线上旧 `martech-github-hook.groovy` 触发的任务路径是不存在的 `ad-products/martechmng-be-ci`，已改为 `ad-products/martechmng-be`。
- Flutter 已纳入统一标准（库 `2309aff`）：参数走 `cdParams(stack:'flutter')`、状态走 `cdStatus`、阶段名统一、新增 `DRY_RUN`（只检出并校验签名凭据）。4 个 Flutter 任务 `DRY_RUN` 通过；**真实打包 / 上传 / 上架没有用新脚本重跑过**（会上传内测轨并发通知），第一次真实 Flutter 发布时留意。
- 审计字段 `trigger=timer|ops`：目前没有定时任务，未实现；出现定时发布时再补。
- Windows 节点 `windows-01`～`windows-04`（204～207）已于 2026-12-22 全部接入并在线。
- 前端 `frontendStatic` 的真实上传 / CDN 校验用的是文件夹级凭据，sandbox 没法跑（构建验证阶段已通过）。

## SRE 需求对照（`下面这份可以直接发给SRE` 逐条）

| 需求 | 状态 | 说明 |
|---|---|---|
| 1 接入配置 5～10 字段、三层配置 | 完成 | `cdCore` + `resources/cd/{company,stacks,targets}.yaml`；Flutter 9～11 个（含凭据 ID，见通用规则 25） |
| 2 发布参数统一为 ENV / BRANCH / RELEASE_NOTE | 完成 | `cdParams` 统一生成，Flutter 同走；`FORCE_BUILD` / `BACKUP_ONLY` / `DRY_RUN` 只给管理员；`HEAD_SHA` 等是内部参数；前端校验在插件发布页 |
| 3 阶段精简 | 完成 | 测试 4 个、生产 6 个，PR 合并 / 通知 / 复用镜像 / 备用服为内部步骤；Flutter 为 构建验证 → 发布审批 → 部署生产 |
| 4 前端、compose 模板；Flutter 合入 master | 完成 | `frontendCdPipeline`、`composeStackPipeline`；4 个 Flutter 任务改引用 `@master`，不再有 `feat/flutter-cd` 库引用 |
| 5 状态与标题 | 完成 | `cdStatus` 八种状态、`#N 测试发布 · sha7` / `#N 正式发布 · sha7`；审批等待与构建耗时分开记（`approvalWaitSec`）；martechmng-fe #9、vega-server #34 类问题由 `post` 兜底 |
| 6 审批、重试、审计 | 完成（`timer`/`ops` 触发来源未做，见遗留） | 审批绑定 sha / 目标 / 镜像 / digest，审计三路落盘并有告警，正式发布审计目录独立保留；`timer`/`ops` 触发来源未做 |
| 7 中文化与术语 | 完成 | 术语表见通用规则；插件权限名待下次发布 `jenkins-platform` 生效 |
| 8 目录显示名与保留 20 次 | 完成 | `display-and-keep.py`；URL 与内部 ID 不变 |
| 9 构建资源 | 大部分完成 | Controller 0 执行器、Linux 池保持；Windows 4 个节点全部在线 |
| Issue #1～#5 | 修复并线上 | 随 `849746c` 起合入 `master`，GitHub master 之后又有 `c3adfd0`、`864f3e6`（审批弹窗列可批准人、无权限提示），当前 mirror / GitHub master = `864f3e6` |
