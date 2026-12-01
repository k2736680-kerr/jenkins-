# vega-api 定稿 · 与业务仓 / Jenkins 任务对齐

> 同步：2026-12-01，业务仓 `main` = `3a89125`，Job 库 `@v1`（= mirror `master` `9da5a35`）。  
> 怎么发、现网：上级 `接入方案.md`。  
> 镜像标签：**永远** `vega-api:<git-sha7>-<arch>`，禁止 `:latest`。正式口 **`8090`**。

| 本目录 | 业务仓 / 用途 |
|---|---|
| `Dockerfile` | 仓根。多阶段镜像内编译；升 Go 改 `ARG GO_IMAGE`；`REVISION` 由流水线传，编进 `internal/version.Revision` |
| `.dockerignore` | 仓根 |
| `cmd/loop/main.go` | 仓 `cmd/loop`，cleaner 每小时跑一次；日志走 slog JSON |
| `docker/docker-compose.yaml` | 仓 `docker/`。占位符 `__IMAGE__` / `__PUBLISH_PORT__` / `__STACK_DIR__` 由流水线替换 |
| `docker/docker-compose.override.example.yaml` | 参考；真文件只在目标机。**端口已由主 compose 发布，override 里不要再写 `ports`** |
| `Jenkinsfile` | 155 任务内联脚本副本（业务仓已删 Jenkinsfile；改任务先改这里再同步） |

业务仓旧的 `deploy/` 和根目录 `docker-compose.yaml` 已删除，本目录同步删除。
