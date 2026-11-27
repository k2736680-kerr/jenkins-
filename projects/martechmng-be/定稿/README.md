# martechmng-be 定稿（已切流）

> 手册真相：`../接入方案.md`。本目录只放参数片段与镜像/compose 定稿副本。

## 现网（2026-11-27）

| 项 | 值 |
|---|---|
| Job | `martechmng-be-ci`，`@Library('jenkins-library@master')` |
| 验收 | `#165` SUCCESS（`ab3e45d`） |
| 测服 | `10.0.30.155:8082` |
| 正式 | `100.105.26.78:2053`（host 网络） |
| 部署节点 | `deployLabel: build`（build 机可 SSH 正式 Tailscale；`test-host`/`155` 只给运维 ACTION） |
| 钉钉 | 已开 |
| 共享库 | `go-image` 已合入 `master`（tip 含 unmute） |

## 本目录保留

| 文件 | 用途 |
|---|---|
| `Jenkinsfile.cd-snippet.groovy` | CD 参数真相（与现网对齐） |
| `Dockerfile` / `.dockerignore` | 业务仓副本 |
| `deploy/docker-compose.yaml` | 业务仓副本 |
| `deploy/docker-compose.override.example.yaml` | 目标机 override 示例 |
| `切流失败原因与预检清单.md` | 踩坑备忘（非日常必读） |

临时 cutover / trial 脚本已移到 `_历史归档/2026-11-27-martech-cutover-临时与旧脚本/`。
