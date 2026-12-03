# 完整发布方案（对齐 martechmng-be-ci）

> 流程以 Go 项目 `ad-products/martechmng-be-ci` 为准（`goCdPipeline` + `martech-github-hook.groovy`）。
> PHP 项目（vega-server）用 `phpCdPipeline`，阶段顺序与 Go 相同，差别只在构建和部署脚本。
> 分支名、主机、端口、目录、健康检查、PHP 版本都是模板变量。下面用 vega 的现值举例。
>
> **本文讲所有项目通用的流程（AI 打开时的完整版）。vega 的具体参数、基础镜像、现状和已定的决定，以 [`发布方案.md`](发布方案.md) 为准**（2026-11-21 起）。两者有出入时听 `发布方案.md`。

---

## 1. 两条轨道

| | 测试分支 | 正式分支 |
|---|---|---|
| vega 分支名（变量） | `testBranch = test` | `prodBranch = main` |
| 别的项目 | 改这个变量即可 | 改这个变量即可 |
| 合入前 | 向该分支提 PR，AI 审核 | 向该分支提 PR，AI 审核 |
| AI 通过之后 | **自动合并**，然后 Jenkins 拉合并结果，CI，**自动部署测试服** | **不自动合并**。Jenkins 先拉 PR 代码做验证。有测试发布权限的人点「发布到测试服」后，才合并、复验、部署到**同一套测试落点** |
| 正式服 | 不到 | 测试落点验收后，有正式发布权限的人再点「发布正式服」 |
| 直接 push（AI 开着） | 不构建 | 仍会走完整 CD：验证 → 部署测试服 → 等正式审批 |

没有接入 AI 的项目：`requireAiReview = false`。代码进入对应分支后，Jenkins 直接拉这次提交做 CI/CD，不查 PR、不等 AI。

vega 现在应保持 `false`。PHP 模板里这个开关一旦设成 `true` 会直接报错退出，Go 模板才接了门禁和 Webhook。

---

## 2. AI 打开时的完整顺序

审核机器人：`adquanta-auto-ci[bot]`。通过标准：该 PR head 上最新结论是 `No findings.`。打开或更新 PR 本身不构建。

### 2.1 测试分支（可重复很多次）

```text
开发向 test 提 PR
    → AI 审核（两个分支都会审，不是只审 test）
    → No findings：Webhook 自动 squash 合并
    → 合并产生的 push 通知 Jenkins
    → 拉这次合并提交的完整代码（锁 SHA）
    → CI
    → 打测试镜像，部署到测试服变量指向的那台机器、那个目录、那个端口
    → 钉钉「测试服已自动部署」
```

直接 push 测试分支：不构建。GitHub 状态会写明「请向测试分支提 PR」。

### 2.2 正式分支

```text
开发向 main 提 PR（从已经验过的 test 合过来）
    → AI 同样审核这次 PR
    → No findings：Webhook 只通知 Jenkins「验证 PR」，不合并
    → Jenkins 拉的是 PR head 的完整代码，跑 CI
    → 钉钉「PR 验证通过，等待发布到测试服」
    → 有「测试环境发布」权限的人点「发布到测试服」
         没人点就不合并、不部署
    → Jenkins squash 合并进 main
    → 对合并结果再验一次（验过的提交 = 即将部署的提交）
    → 用测试服那组变量，把 main 部署到同一套测试落点
    → 钉钉「测试服部署成功，请验收」
    → 有「正式环境发布」权限的人点「发布正式服」
         测试发布权限不算。没人点就停在测试服
    → 另打正式架构镜像，部署到正式服变量指向的机器
    → 成功后写 current-image，钉钉「正式服部署成功」
```

正式分支若有人直接 push（不走 PR）：验证 → 自动部署同一套测试落点 → 停在「发布正式服」。中间不再点「发布到测试服」。

### 2.3 拉的是什么代码

每次拉的是**这一次提交的完整项目快照**，不是只拉 diff。浅克隆只少拉历史，工作区文件是完整的。镜像必须能独立运行，缺文件会直接挂。

---

## 3. 模板变量

任务剧本只调用一次模板。Go 用 `goCdPipeline`，PHP 用 `phpCdPipeline`。换项目只改变量。

### 3.1 公共

| 变量 | 含义 | vega |
|---|---|---|
| `projectName` | 项目名，默认容器名 | `vega-server` |
| `repo` | 业务仓 | `git@github.com:mario-moyoung/vega-server.git` |
| `credentialsId` | 拉代码 | `git-mario` |
| `testBranch` | 测试分支名 | `test` |
| `prodBranch` | 正式分支名 | `main` |
| `requireAiReview` | AI/PR 开关。Go 默认开；PHP 接好门禁前必须 `false` | `false` |
| `enableProd` | 是否允许走到正式服 | `true` |
| `imageRepo` | 镜像仓库 | `moyoung-cn-guangzhou.cr.volces.com/service/vega-server` |
| `registryCredential` | 仓库登录 | `volcengine-registry` |
| `dingtalkCredential` | 钉钉 | `dingtalk-webhook` |
| `approvalHours` | 「发布到测试服」等待 | 8 小时 |
| `prodApprovalHours` | 「发布正式服」等待 | Go 默认 24 小时 |

### 3.2 测试服（测试分支，以及正式分支的预发，都用这组）

| 变量 | 含义 | vega |
|---|---|---|
| `testDeployTarget` | 展示名 | `test-214` |
| `deployHost` | 测试机 | `10.0.80.214` |
| `deploySshCredential` | SSH | `vega-test-ssh` |
| `deploySshUser` | 用户 | `deploy` |
| `publishPort` | 容器 80 → 宿主 | `8180` |
| `stackDir` | 部署目录 | `/data/stacks/vega-server` |
| `volumeRoot` | 数据目录 | `/data/volumes/vega-server` |
| `envFile` | 环境文件 | `/data/stacks/vega-server/.env` |
| `deployHealthHost` | 健康检查 Host | `vega.test.moyoung.com` |
| `deployHealthPath` | 路径 | `/admin/auth/login` |
| `deployHealthPort` | 反代端口，不是应用端口 | `81` |
| `deployContainer` | 反代容器 | `develoment` |
| `migrate` | 是否迁表 | `true` |
| `phpVersion` | PHP 版本，推出基础镜像 | `8.5` → `php-runtime:8.5-fpm-amd64` |
| `imagePlatform` | 测试架构 | `linux/amd64`，tag 无后缀 |

### 3.3 正式服（只有「发布正式服」点过之后才用）

| 变量 | 含义 | vega |
|---|---|---|
| `prodDeployTarget` | 展示名 | `prod-14` |
| `prodHost` | 正式机 | `10.0.10.5` |
| `prodSshCredential` | SSH | `prod-deploy-ssh` |
| `prodSshUser` | 用户 | `deploy` |
| `prodPublishPort` | 旁路端口，不动宝塔 :80 | `19999` |
| `prodStackDir` | 部署目录 | `/data/stacks/vega-server` |
| `prodVolumeRoot` | 数据目录 | `/data/volumes/vega-server` |
| `prodEnvFile` | 环境文件 | `/data/stacks/vega-server/.env` |
| `prodHealthHost` | 直连，无反代 | `10.0.10.5` |
| `prodHealthPath` | 路径 | `/admin/auth/login` |
| `prodHealthPort` | 必须空 | 空 |
| `prodMigrate` | 现网库先不动 | `false` |
| `prodImagePlatform` | 架构 | `linux/arm64` |
| `hostGateway` | 容器访问宿主 | `10.0.10.5` |

镜像名（**所有项目同一套**，见 `shared/docs/所有项目通用规则.md` §5）：

```text
<仓库名>:<git-sha7>-<arch>
例：vega-server:4775b8f-arm64

测试 amd64：<imageRepo>:<git-sha7>-amd64
正式 arm64：<imageRepo>:<git-sha7>-arm64
```

不用构建号，不用 `linux-` 前缀。旧写法 `-b<构建号>[-linux-arm64]` **作废**。

测试服和正式服是同一套 8.5 应用，只差架构。正式的基础镜像 `php-runtime:8.5-fpm-arm64` 由 `phpVersion` 和 `prodImagePlatform` 推出，不用另写。

---

## 4. 目录、日志、镜像记录

每台机器同一套结构，路径里的项目名来自变量。

```text
/data/stacks/<project>/
  docker-compose.yaml            每次部署按模板重写
  docker-compose.override.yaml   手改只写这里，部署不碰
  .env                           600，deploy 可读。密码不进 Jenkinsfile、不进镜像
  current-image                  600。成功后写入本次完整镜像名

/data/volumes/<project>/
  framework/                     cache、sessions、views
  bootstrap-cache/
  app-uploads/                   storage/app
  uploads/                       站点图片。vega 正式服约 7.3GB，不能删

```

PHP 项目的日志走容器 stdout/stderr（`LOG_CHANNEL=stderr`），Docker json-file 单文件 50MB、保留 5 个，不挂 `/data/logs`。宝塔 `:80` 和 `/www/wwwroot/vega-server` 不作为发布目录。

### 成功时记下的版本

| 位置 | 内容 | 何时写 |
|---|---|---|
| 目标机 `/data/stacks/<project>/current-image` | 完整镜像名 | 健康检查通过之后 |
| 同一次部署开始时读出的上一行 | 记在脚本变量 `PREV` | 用来回滚，不另存一份业务文件 |
| Go 构建机 `$HOME/cd-baselines/<project>/current-image.txt` | git 短 SHA | 正式部署成功后 |
| 同目录 `previous-image.txt` | 上一份 SHA | 正式部署开始前，从 current 拷过去 |
| 同目录 `pending-image.txt` | 本次准备发布的 SHA | 正式部署开始时 |

PHP 镜像部署以目标机 `current-image` 为回滚依据。Go 的 `cd-baselines` 是构建机上的另一份记录，给正式轨道对照用。

---

## 5. 失败与回滚

顺序固定：

1. 拉镜像。本地已有这次 tag 就复用。
2. `migrate=true` 时，用**新镜像**起一次性容器迁表。失败则**不切换**正在跑的容器，线上仍是上一版。
3. 按模板重写 `docker-compose.yaml`，`compose up`。
4. 健康检查：容器在跑，且 HTTP 为 200/301/302。测试服再探反代端口；正式服反代端口为空则跳过。
5. 通过后才把新镜像写入 `current-image`。

健康检查失败时：

| 情况 | 动作 |
|---|---|
| 有上一版，且不是当前镜像 | 用 `PREV` 重写 compose 再 up。成功日志 `ROLLBACK_OK`。表不回滚 |
| 没有上一版（第一次） | 不回滚，日志 `ROLLBACK_SKIPPED` |
| 上一版就是这次镜像 | 不回滚 |
| `ALLOW_NO_ROLLBACK=1`（形态切换的第一次） | 不自动回滚，人工处理 |
| 回滚后再检查仍失败 | 日志 `ROLLBACK_FAILED`，人上看容器日志 |

钉钉失败卡片写明：镜像会回滚；数据库迁移不会自动撤销。

---

## 6. 钉钉卡片

版式在共享库 `dingCard`。凭据 `dingtalk-webhook`。标题必须以关键词 `GitHub` 结尾，否则机器人拒收。只 @ 提交人，不 @ 合并人和审批人。按钮「查看构建日志」打开本次 `BUILD_URL/console`。点正文不会跳转。

标题：`✅/❌/⏳/⏹ 成功|失败|等待操作|已取消 · <项目名> · GitHub`

正文固定有：结果一句话、人、环境、项目和构建号、时间。下面按场景加行。

| 时机 | 结果 | 标题句 | 主要行 |
|---|---|---|---|
| 测试分支部署成功 | 成功 | 测试服已自动部署，验证已通过 | 目标、分支、合并人、版本、说明 |
| 正式分支 PR 验证过，还没合并 | 成功 | PR 验证通过，等待发布到测试服 | PR 号、验证版本、下一步、测试服、说明 |
| main 已部署到测试服 | 成功 | 测试服部署成功，请验收 | 目标、下一目标（正式服）、分支、提交人、版本、说明 |
| 正式服成功 | 成功 | 正式服部署成功 | 目标、分支、合并人、提交人、版本、说明。人是批准人 |
| 验证失败，还没部署 | 失败 | 验证失败，还没有部署 | 分支、提交人、版本、说明、日志里的原因 |
| 部署失败 | 失败 | 测试服/正式服部署失败 | 同上，另有正式发布人。提示镜像回滚、表不回滚 |
| 人点了 Abort | 已取消 | 已取消，停在测试发布或正式发布 | 分支、合并人、提交人、版本、说明 |

PHP 流水线已经会发：测试分支成功、main 测发成功、正式成功、失败、取消。还没有「等待发布到测试服」这一张，因为 PHP 还没有 PR 模式的那三个阶段。

---

## 7. 权限

| 按钮 | 权限 | 说明 |
|---|---|---|
| 发布到测试服 | 测试环境发布，且同时有构建权限 | 只在 AI 打开、正式分支走 PR 时出现 |
| 发布正式服 | Jenkins 全局 admin 角色（PHP 见 `发布方案.md` §8），测试权限不算 | 必须人工点。同时要有构建权限，否则按钮点不动 |

审批阶段 `agent none`，等待时不占构建机。

---

## 8. PHP 相对 Go 还没接上的部分

流程目标与 Go 相同。vega 现在还差这些，缺一项就不能把 `requireAiReview` 打开：

| 项 | Go（ad-products/martechmng-be-ci） | PHP（vega）现状 |
|---|---|---|
| Webhook | `martech-github-hook.groovy`，仓库和任务名写死 martech | 没有 vega 的 hook。要做成按项目配置仓库、任务、`testBranch`、`prodBranch` |
| 测试分支门禁 | AI 通过才自动合并并构建；直接 push 不构建 | `requireAiReview=true` 直接报错 |
| 正式分支 PR | 验证 PR → 点测发 → 合并复验 → 测服 → 点正式 | 没有「通知待测发 / 审批测发 / 合并并复验」 |
| 分支变量 | `test` / `master` | 已定 `test` / `main`。Jenkins 任务里还是旧的两个 `main`，等共享库改完再换 |
| 测试机 SSH | martech 走自己的部署机 | `vega-test-ssh` 可用，登 `deploy@10.0.80.214` |
| 镜像记录与回滚 | 构建机 baselines + 目标机发布 | 目标机 `current-image` + 健康失败回滚上一镜像，已在 `image-deploy.sh` |
| 钉钉 | 第 6 节全部场景 | 缺「等待发布到测试服」 |
| 日志 | 按 `/data/logs/<project>` | PHP 走 stdout，不挂日志目录 |

---

## 9. vega 落地顺序

见 [`发布方案.md`](发布方案.md) §12。本轮 `requireAiReview=false`；Webhook 和 AI / PR 三段下一轮再接到 `phpCdPipeline`，vega 确认 AI 机器人已装到仓库后再改 `true`。
