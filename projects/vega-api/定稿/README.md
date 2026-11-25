# vega-api 定稿 · 与业务仓一致的文件

> **已上线（2026-11-25）**。日常怎么发、探活：见上级 `接入方案.md`（手册，不是待实施清单）。  
> 镜像标签：**永远** `vega-api:<git-sha7>-<arch>`，禁止 `:latest`。

| 本目录 | 业务仓路径 |
|---|---|
| `Dockerfile` | `Dockerfile`（含 `cmd/loop`；升 Go 改 `ARG GO_IMAGE`） |
| `.dockerignore` | `.dockerignore` |
| `deploy/docker-compose.yaml` | `deploy/docker-compose.yaml`（`image: __IMAGE__`） |
| `deploy/docker-compose.override.example.yaml` | 参考；真文件只在目标机（正式机 **不要**写 `8090` ports） |
| `Jenkinsfile` | 任务参数权威副本 |
