# 流水线按业务仓 compose 部署

以业务仓 `docker/docker-compose.yaml` 为准。流水线只钉死镜像、栈目录、端口和 `SERVICE_VERSION`，其余原样写到目标机。人手动 `docker compose up` 跑的也是这一版。

## 目标机上的文件

| 业务仓写法 | 写到目标机时变成 |
|---|---|
| `__IMAGE__` 等占位符 | 照旧替换 |
| `${IMAGE}`、`${IMAGE:-任意}` | 本次镜像 `<sha7>-<arch>` |
| `<本项目镜像仓库>:latest` | 本次镜像。只换本项目仓库，别的镜像不动 |
| `${STACK_DIR}`、`${STACK_DIR:-任意}` | 本机栈目录（备用服是 `/Users/mario/docker/<项目>`） |
| `${HOST_PORT}`、`${HOST_PORT:-任意}` | 本环境 `publishPort` |
| 写死的正式端口 `"<正式口>:<容器口>"` | 测试 / 备用环境换成本环境端口；生产环境不变。只换 `ports:` 下以 `"<正式口>:` 开头的行 |
| `SERVICE_VERSION: "<任意>"` | 本次 sha7 |
| 锚点、挂载、日志、环境变量、command | 原样 |

回滚时用上一版镜像重新渲染，回到上一版。

每次发布重写目标机 `docker-compose.yaml`。发现手改就归档到 `.archive/compose/`。override 只建一次，之后不碰；override 里不要写 `image`。

## 发布前自检

`compose up` 之前跑 `docker compose config`（合并 override）。失败就不切换，线上仍是上一版：

1. compose 能解析，否则 `DEPLOY_FAILED: compose 语法错误`。
2. 用到本项目镜像的服务，镜像等于本次镜像。还有 `:latest` 就失败，避免 override 里的 `image` 盖掉本次镜像。
3. 健康检查里的容器名都在 compose 里。

## Override 与敏感配置注入（ADQ-809）

- **业务服务（`deploy.sh`）**：未传 `-f`，Docker Compose 自动合并同目录 override；`seed_override()` 识别 `.yaml` / `.yml` / `compose.override.*`，已有任意一种时不重复新建空文件。
- **中间件（`composeDeploy.groovy`）**：默认 `docker compose` 模式下自动探测 `docker-compose.override.{yaml,yml}` / `compose.override.{yaml,yml}`（先 compose 同目录，再看栈根目录），存在则追加 `-f <override>` 合并，不存在保持原命令不变；跳过自定义 `composeCmd`（如 `jumpserver` 的 `bash compose.sh`）。
- **敏感配置（`secretEnv` / `secretYaml`）**：
  - `.env` 型：`secretEnv: [ENV_KEY: 'jenkins-cred-id']`（Secret text），`.env` 中写 `ENV_KEY=${ENV_KEY}` 或旧值；
  - `config.yaml` 型：`secretYaml: [file: 'config.yaml', keys: ['database.password': 'jenkins-cred-id']]`（嵌套路径，保留注释与缩进）；
  - 统一由 `cdSecretEnv.groovy` 以纯 ASCII `KEY:BASE64` 流经 stdin 传给目标机 `inject-env-secrets.py` 原地原子替换（先备份 `0600` 到 `.archive/config/`、保留原文件权限和属组，无 `chgrp` 权限时原地覆写保留 inode、全程 `set +x`、日志零明文、构建节点无需 `python3`）。
  - `composeDeploy.groovy` 先执行 `remotePre`（如 `magpie` 刷新模板），再注入 `secretEnv`；`cdDryRun` / `composeDryRun` 会自动校验目标机 `python3` 和 override 状态。

规则摘要也写在 `所有项目通用规则.md`「compose 两种写法都支持」。
