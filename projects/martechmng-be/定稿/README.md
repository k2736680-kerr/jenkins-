# martechmng-be 定稿（已切流 · compose 在 docker/）

> 手册真相：`../接入方案.md`。本目录只放参数片段与镜像/compose 定稿副本。  
> 2026-12-01：按「已有 Go 项目迁 docker/」从 `deploy/` 迁到 `docker/`（对齐 vega-api）。

## 现网

| 项 | 值 |
|---|---|
| Job | `ad-products/martechmng-be-ci`，`@Library('jenkins-library@master')`；无备用服 |
| 测服 | `10.0.30.155:8082` |
| 正式 | `100.105.26.78:2053`（host 网络） |
| 部署节点 | `deployLabel: test-host`（155；通 Tailscale 正式机） |
| compose | **`docker/docker-compose.yaml`**（禁止再开 `deploy/`） |
| 容器名 | **`martechmng-be`**（与正式服现网 / 仓内 compose 一致；勿抄 vega `-app`） |
| 占位符 | `__IMAGE__` / `__IMAGE_TAG__` / `__STACK_DIR__` / `__PUBLISH_PORT__` |
| 钉钉 | 已开 |

## 本目录保留

| 文件 | 用途 |
|---|---|
| `Jenkinsfile.cd-snippet.groovy` | CD 参数真相（与现网对齐） |
| `Dockerfile` / `.dockerignore` | 业务仓副本 |
| `docker/docker-compose.yaml` | 业务仓副本 |
| `docker/docker-compose.override.example.yaml` | 目标机 override 示例 |
| `切流失败原因与预检清单.md` | 踩坑备忘（非日常必读） |

旧 `定稿/deploy/` 已废弃，以 `docker/` 为准。
