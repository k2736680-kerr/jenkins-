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
| 7 | 审计三路失败 | 部分通过 | 集中目录（第 2 路）写失败：`PROD_AUDIT_WRITE_FAILED sink=2`，构建 UNSTABLE，钉钉告警缺凭据时只记日志；第 1 路（任务目录）和第 3 路（归档）代码对称，未能在 sandbox 制造不可写 |
| 8 | `Restart from Stage` →「部署生产」被拦 | 未实测 | 只有跑过「部署生产」的构建才能从该阶段重启，而那必须有人点过批准；代码路径 `assertApproved` → `BLOCKED_RESTART_BYPASS` 已复核。切换后第一次真实生产发布若失败，顺手验证 |
| 9 | 审批后镜像 digest / sha 变化 | 通过 | sandbox 任务 `ac-gate` 模拟审批后的 env：digest 或 sha 不一致都 `BLOCKED_APPROVAL_MISMATCH`，一致则放行 |
| 10 | 标题和描述格式 | 通过 | `#N 测试发布 · sha7` / `#N 正式发布 · sha7`，字段齐全 |
| 11 | 发布页 | 通过 | 在一次性 Jenkins（同镜像、真实插件 jpi、两个账号）里：管理员能看到高级选项，普通用户看不到且手工提交 `dryRun` 被拒；生产环境发布说明为空时前端拦截。已清理 |
| 12 | 新 Jenkinsfile 的 `DRY_RUN` | 通过 | 21 个栈任务 + 5 个 compose 任务逐个 `DRY_RUN` 通过；21 个栈任务另有 `cdEquiv` 有效配置等价校验，无意外差异。前端两个（Vercel / 静态站）在 sandbox 跑过完整流程（Vercel 测试发布成功；静态站构建验证通过，上传受文件夹级凭据限制） |
| 13 | 页面、钉钉卡片无旧术语 | 通过（代码层） | 库、插件、init 脚本、文档里只剩兼容别名（`opsParams.legacyActions`、`cdResolveTrack` 旧 ENV 值、`prodApprovalGate` 旧阶段名） |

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
- Flutter 流水线只做了语法检查和术语（阶段名）修改，没有跑过真实打包。
- 前端 `frontendStatic` 的真实上传 / CDN 校验用的是文件夹级凭据，sandbox 没法跑（构建验证阶段已通过）。
