# 方案：流水线按业务仓 compose 原样部署（评审稿）

> 状态：**2026-12-01 已评审通过并实施**（三条确认项都同意）。
> - 共享库：`resources/deploy.sh`（`render()` 新规则 + `verify_compose()`）、`vars/imageDeploy.groovy`（`portFrom()` + `renderPlaceholders()` 换写死正式口）。改动被 root 的 `e61d1b9` 一并提交（提交说明是 PHP 通知，内容含本方案）；标签 **`v4`** = `e61d1b9`；回退标签 `pre-compose-as-is-20261201`。
> - 顺手修复：`78be2a5` 重构后 `render()` 漏了 `__NAME__`、`__GIT_SHA__`（phact / fusionhub / deneb 在用），已补回。
> - 验证：worker-05 上 `docker compose config` 四种情况（正常 / 回滚渲染 / override 写 `:latest` 被拦 / 容器名不对被拦）全对；vega-api `#68` 测试环境 SUCCESS。
> - 未做：§4 第 5 步 vega-server（Frank 正在跑该任务，未插队）；第 6 步真实故障回滚演练（只做了渲染 + config 验证）。
> 依据：2026-12-01 只读核对。共享库 155 mirror `master` = `78be2a5`（部署已统一到 `resources/deploy.sh` + `vars/imageDeploy.groovy`，Go / PHP 共用）。
> 原则：**以业务仓 `docker/docker-compose.yaml` 为准**。同事写什么，流水线就部署什么；流水线只把「镜像、栈目录、端口」三类值钉死，其余一个字不改。

## 1. 现状

### 1.1 同事的新写法（已在业务仓 / 生产环境出现）

| 写法 | 出现在 |
|---|---|
| `image: <仓库>:latest`（写在 compose 或 override 里） | vega-api 正式机手改版、pollux、proxima、sirius-proxy、sirius-grpc、alphecca-grpc、moy-requestly、volcengine-web |
| `image: ${IMAGE:-<仓库>:latest}` | vega-server |
| `${STACK_DIR:-/data/stacks/<项目>}` | 上面全部 |
| `${HOST_PORT:-18001}:80` | vega-server |
| 端口写死为正式端口，如 `"8090:8080"`、`"18008:80"` | vega-api 手改版、pollux、proxima |
| `x-app: &app` / `x-common: &common` 锚点、`<<: *app` | vega-api 手改版、pollux、proxima、vega-server |
| `SERVICE_VERSION: "<固定 sha7>"` | 多数项目 |
| 日志 `100m` / `3` | 多数项目（已推进业务仓） |

### 1.2 现在的流水线怎么处理（`resources/deploy.sh`）

1. 用业务仓 compose 当模板，只替换 `__IMAGE__` `__PUBLISH_PORT__` `__STACK_DIR__` 等占位符。
2. 每次发布重写目标机 `docker-compose.yaml`；发现手改就归档到 `.archive/compose/`。
3. `deploy.env` 用 `set -a` 加载，所以 `IMAGE`、`STACK_DIR` 在流水线自己执行 `compose up` 时会被带进去。

### 1.3 冲突点

| # | 问题 | 后果 |
|---|---|---|
| 1 | 写死 `:latest` | 流水线打的 `<sha7>-<arch>` 用不上，实际跑的是 `:latest` |
| 2 | `${IMAGE:-…:latest}` | 流水线 up 时能用新镜像；**人手动 `docker compose up` 会退回 `:latest`**；**回滚失效**（回滚时环境里的 `IMAGE` 仍是新镜像） |
| 3 | `${HOST_PORT:-…}` | 流水线不传 `HOST_PORT`，测试环境 / 备用服会用正式端口的默认值 |
| 4 | 端口写死成正式端口 | 测试环境（如 vega-api 8181）、备用服用错端口 |
| 5 | `SERVICE_VERSION` 写死 | 日志里的版本号是旧的 |

## 2. 改法（只改共享库，所有项目一起生效）

### 2.1 目标机上的文件

目标机 `docker-compose.yaml` = **业务仓文件原样** + 以下值钉死。人以后手动 `docker compose up`，跑的还是这次发布的镜像和端口。

| 业务仓写法 | 写到目标机时变成 | 谁做 |
|---|---|---|
| `__IMAGE__` 等占位符 | 照旧替换 | 现有逻辑，不变 |
| `${IMAGE}`、`${IMAGE:-任意}` | `<本次镜像>` | `deploy.sh` `render()` |
| `<本项目镜像仓库>:latest` | `<本次镜像>` | `deploy.sh` `render()`。只换本项目仓库（`IMAGE` 去掉 tag 那段），别的镜像不动 |
| `${STACK_DIR}`、`${STACK_DIR:-任意}` | 本机栈目录（备用服是 `/Users/mario/docker/<项目>`） | `deploy.sh` `render()` |
| `${HOST_PORT}`、`${HOST_PORT:-任意}` | 本环境 `publishPort` | `deploy.sh` `render()` |
| 写死的正式端口 `"<正式口>:<容器口>"` | 测试 / 备用环境换成本环境 `publishPort`；正式不变 | `imageDeploy.groovy` `renderPlaceholders()`（只有它知道正式口）；只换引号内 `"<正式口>:` 开头的端口行 |
| `SERVICE_VERSION: "<任意>"` | `SERVICE_VERSION: "<sha7>"` | `deploy.sh` `render()` |
| 锚点、挂载、日志、环境变量、command 等 | **原样** | — |

回滚：`write_compose "${PREV}"` 重新渲染时，以上规则用上一版镜像，自然回到上一版（修掉冲突 #2）。

### 2.2 发布前自检（失败就不切换，线上还是上一版）

在 `compose up` 之前执行 `docker compose config`（会合并 override）：

1. 能解析，否则报 `DEPLOY_FAILED: compose 语法错误：<原文>`。
2. 用到本项目镜像仓库的每个服务，镜像都等于本次镜像；还有 `:latest` 就报 `DEPLOY_FAILED: <服务> 仍是 :latest（检查 override 里的 image）`。
   - 例：sirius-proxy 等项目把 `image: …:latest` 写在**目标机 override** 里，override 优先级更高，会盖掉流水线钉死的镜像。这种情况必须报错，不能静默跑 `:latest`。
3. 健康检查里的容器名在 compose 里都存在，否则报错列出差异。

### 2.3 不改的

- 手改检测与归档（`.last-generated.yaml`、`.archive/compose/`）照旧。
- override 只建一次，永远不碰。
- 健康检查、回滚、镜像清理照旧。
- 业务仓用老占位符写法的项目（vega-api 现版、phact、fusionhub、deneb）行为不变。

## 3. 各项目要做的事

| 项目 | 业务仓 compose | 流水线改完后 | 还要人做 |
|---|---|---|---|
| vega-api | 占位符写法（正式机手改版**没进仓库**） | 照常 | 同事要用新写法，就把正式机那份提交进业务仓 `test` 分支（我也可以代提交） |
| vega-server | `${IMAGE:-…}` / `${HOST_PORT}` / `${STACK_DIR}` | 镜像、端口钉死，回滚可用 | 无（项目暂停，先测试环境验证） |
| pollux、proxima | `:latest` + 写死正式端口 | 可接入；测试环境端口自动换 | 接入时建任务（需你批准） |
| sirius-proxy | compose 无 image，`:latest` 在目标机 override | 自检会拦下（§2.2-2） | 把 override 里的 `image:` 删掉，或把 image 搬进业务仓 compose |
| sirius-grpc、alphecca-grpc | 已切流：业务仓 compose 有 ports；正式 override 已去 `image`/`ports`（2026-12-02） | — | 已处理 |
| moy-requestly、volcengine-web | 同上 | 同上 | 先找到业务仓 |
| phact、fusionhub、deneb | 占位符写法 | 不变 | 无 |
| martechmng-be | 占位符写法（另一台机） | 不变 | 无 |

## 4. 实施步骤（评审通过后）

| # | 做什么 | 验证 | 回退 |
|---|---|---|---|
| 1 | 拉 155 mirror 最新 `master`，确认没人正在改 `deploy.sh` / `imageDeploy.groovy`；打标签 `pre-compose-as-is-<日期>` | 标签存在 | — |
| 2 | 改 `resources/deploy.sh`：`render()` 加 §2.1 规则；`compose up` 前加 §2.2 自检 | 本地用 vega-api 手改版、pollux、vega-server、sirius-proxy（含 override）四份样本跑 `render` + `docker compose config`，逐份看输出 | `git revert` |
| 3 | 改 `vars/imageDeploy.groovy`：`renderPlaceholders()` 加写死正式端口的替换 | Jenkins 语法检查 | `git revert` |
| 4 | vega-api 跑 `test`：测试环境 8181，健康 200 | 测试环境 `docker compose config` 镜像 = `<sha7>-amd64` | 回退标签 |
| 5 | vega-server 跑 `test`（只测试环境） | 镜像钉死、端口 8180、手动 `docker compose up` 不变 `:latest` | 同上 |
| 6 | 故意让健康失败一次（测试环境），确认回滚回到上一版镜像 | `current-image` 与容器镜像都是上一版 | 同上 |
| 7 | 打新标签 `v4`；vega-api 任务改 `@v4`，其余任务 `@master` 自动生效 | — | 任务改回 `@v3` |
| 8 | 更新文档：`所有项目通用规则.md`（新增「compose 两种写法都支持」）、`新项目接入清单.md`、各项目接入方案 | — | — |

生产环境不在本方案里跑。正式发布照旧由有权限的人点。

## 5. 风险

| 风险 | 处理 |
|---|---|
| 共享库今天还有别人在改（`root`、`jenkins-lib` 多次提交） | 步骤 1 先对齐最新 tip；改前在群里说一声；只动 `render()`、自检和 `renderPlaceholders()` 三处 |
| 端口替换误伤（例如容器内端口恰好等于正式口） | 只换以 `"<正式口>:` 开头、且在 `ports:` 段下的行；替换后 `docker compose config` 再核一次端口 |
| override 里写了 `:latest` 的项目，改完后发布会被自检拦下 | 这是有意的：否则线上会悄悄跑 `:latest`。表 §3 已列出要清理的项目 |
| 同事继续手改目标机 `docker-compose.yaml` | 照旧：下次发布归档并按业务仓重写。约定写进 override 头注释：**长期改动提交业务仓，单机差异写 override** |

## 6. 要评审确认

1. 目标机文件「业务仓原样 + 钉死镜像 / 目录 / 端口 / SERVICE_VERSION」，可以吗？
2. override 里写 `:latest` 时让发布失败（§2.2-2），可以吗？
3. vega-api 正式机手改版是否要进业务仓？进的话，我代提交到 `test` 分支，还是同事自己提交？
