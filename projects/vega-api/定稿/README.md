# vega-api 定稿 · 进业务仓的文件

> **现网定稿（2026-11-25）**：多阶段镜像内编译 + `goImageFromDockerfile`。怎么发见 `接入方案.md` **§0**。  
> 镜像标签：**永远** `vega-api:<git-sha7>-<arch>`，禁止 `:latest`。

| 本目录 | 业务仓路径 |
|---|---|
| `Dockerfile` | `Dockerfile`（需 `cmd/loop`） |
| `.dockerignore` | `.dockerignore` |
| `deploy/docker-compose.yaml` | `deploy/docker-compose.yaml`（`image: __IMAGE__`） |
| `deploy/docker-compose.override.example.yaml` | 参考；真文件只在目标机 |
| `Jenkinsfile` | Jenkins 任务 / 可进仓 |
