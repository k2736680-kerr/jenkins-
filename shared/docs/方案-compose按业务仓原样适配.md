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

规则摘要也写在 `所有项目通用规则.md`「compose 两种写法都支持」。
