# vega-api 定稿 · 与业务仓 / Jenkins 任务对齐

> **已上线可归档（2026-11-26）**。怎么发、归档结论：上级 `接入方案.md` §0。  
> 镜像标签：**永远** `vega-api:<git-sha7>-<arch>`，禁止 `:latest`。  
> 正式口：**`8090`**（`Jenkinsfile` `prod.publishPort`）。

| 本目录 | 业务仓 / 用途 |
|---|---|
| `Dockerfile` | 仓根（含 `cmd/loop`；升 Go 改 `ARG GO_IMAGE`） |
| `.dockerignore` | 仓根 |
| `deploy/docker-compose.yaml` | `image: __IMAGE__`；端口由流水线注入 |
| `deploy/docker-compose.override.example.yaml` | 参考；真文件只在目标机，**不要写 ports** |
| `Jenkinsfile` | 155 任务内联脚本权威副本（改口先改这里再同步任务） |
