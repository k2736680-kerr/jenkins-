# vega-api 定稿 · 与业务仓 / Jenkins 任务对齐

> 同步：2026-12-01，业务仓 `main` = `3a89125`，Job 库 `@master`（所有项目统一；compose 按业务仓原样部署自 `e61d1b9` 起），含备用服 backup-mini。业务仓 `test` = `020d46c`，`main` 同 `020d46c`（`#69` 已发正式 + 备用服）。  
> 怎么发、现网：上级 `接入方案.md`。  
> 镜像标签：**永远** `vega-api:<git-sha7>-<arch>`，禁止 `:latest`。正式口 **`8090`**。

| 本目录 | 业务仓 / 用途 |
|---|---|
| `Dockerfile` | 仓根。多阶段镜像内编译；升 Go 改 `ARG GO_IMAGE`；`REVISION` 由流水线传，编进 `internal/version.Revision` |
| `.dockerignore` | 仓根 |
| `cmd/loop/main.go` | 仓 `cmd/loop`，cleaner 每小时跑一次；日志走 slog JSON |
| `docker/docker-compose.yaml` | 仓 `docker/`（test `020d46c`）。同事的正式服写法原样：`x-app` 锚点、`:latest`、`${STACK_DIR:-…}`、写死 `8090`。流水线（库 `v4`）写到目标机时钉死镜像 / 目录，测试服把 8090 换成 8181 |
| `docker/docker-compose.override.example.yaml` | 参考；真文件只在目标机。**端口已由主 compose 发布，override 里不要再写 `ports`** |
| `Jenkinsfile` | 155 任务内联脚本副本（业务仓已删 Jenkinsfile；改任务先改这里再同步） |

业务仓旧的 `deploy/` 和根目录 `docker-compose.yaml` 已删除，本目录同步删除。
