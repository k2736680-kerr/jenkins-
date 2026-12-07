# build worker 标准（worker-02 / 03 / 04 / 05）

> 更新：2026-12-07。4 台 worker 必须**完全一样**：任何构建落到任何一台都能跑。
> 以前缺东西的原因：worker 是不同时间手工装的，没有标准和检查。worker-04 原是部署跳板，后来才进 build 池，漏了镜像加速（11-30 也缺过 arm64 模拟器）。本地 golang 镜像只是「跑过哪个项目就留下哪个」的缓存。

## 1. 标准

| 项 | 要求 |
|---|---|
| label | `build linux go php`；Jenkins agent 用户 `gnillor` |
| Docker 镜像加速 | 4 台 `/etc/docker/daemon.json` 的 `registry-mirrors` **同一份列表**（以 worker-05 为准）。Worker 不能直连 Docker Hub / gcr |
| buildx | 系统级插件（`/usr/libexec/docker/cli-plugins` 或 `/usr/local/lib/docker/cli-plugins`） |
| arm64 模拟 | 系统包 `qemu-user-static` + `binfmt-support`，重启不丢 |
| 编译镜像 | 各业务 Dockerfile 里的 `ARG GO_IMAGE`：现为 `golang:1.26.1`（spica-go）、`golang:1.27.4`（vega-api） |
| 运行 / 基础镜像 | `go-runtime:alpine3.20-r4-amd64` / `-arm64`；`php-runtime:8.5-fpm-nginx-amd64` / `-arm64`；`node-build:26-bookworm-r1-amd64` / `-arm64`；`node-runtime:26-bookworm-slim-r1-amd64` / `-arm64`（Next，见下。deps 镜像不进基线） |
| 工具 | `curl` `git` `sha256sum` `gzip` `tar`（没有 python3，脚本用 sh / sed / grep） |
| 安装方式 | 一律系统级、持久，不用临时容器 |

## 2. 检查

脚本：`shared/jenkins-init/worker-baseline-check.sh`（只读，逐项输出 `OK` / `MISS`）。

什么时候跑：
- 新加 worker；
- 项目换 Go 版本（改了 `ARG GO_IMAGE`）或换基础镜像（含 node-build / node-runtime 烤好或升 `r2`）；
- 构建报「拉不到镜像」「exec format error」。

## 3. 2026-12-03 实查

检查脚本：`shared/jenkins-init/worker-baseline-check.sh`。

补齐前：

| worker | registry-mirrors | 缺的镜像 |
|---|---|---|
| 02 | daocloud | `golang:1.26.1`、go-runtime arm64、php-runtime 8.5-fpm-nginx amd64 |
| 03 | daocloud、1ms | `golang:1.26.1`、go-runtime arm64、php-runtime 8.5-fpm-nginx amd64 / arm64 |
| 04 | 无 | `golang:1.26.1`、go-runtime amd64 / arm64 |
| 05 | daocloud、dockerproxy、1panel、1ms | `golang:1.26.1` |

buildx、qemu-user-static、binfmt-support、curl、git、sha256sum、gzip、tar 补前就是齐的。`golang:1.27.4` 补前 4 台都有。

补齐：02/03/04 的 `registry-mirrors` 改成和 05 同一份（改前备份 `/etc/docker/daemon.json.bak-20261203`）。当时没有在跑的构建，重启了这 3 台的 docker。jenkins-agent 的重启策略是 always，重启后 4 台 agent 都在线。缺的镜像已拉到本地。

补齐后 4 台每一项都是 OK。镜像加速列表都是：

```text
https://docker.m.daocloud.io
https://dockerproxy.net
https://docker.1panel.live
https://docker.1ms.run
```

## 4. Node 基础镜像（2026-12-07）

Next 对照 Go/PHP：`node-build`（编译器）+ `node-runtime`（slim）。做法、标签、什么时候重烤、业务 Dockerfile 样板在 `方案-Next基础镜像.md`。

检查脚本里这 4 条在 **r1 推进火山仓之前是 MISS，预期如此**，不要当成 worker 缺包。`<项目>-deps` 跟着 lockfile 走，不进这张表。
