# build worker 标准（worker-01 / 02 / 03 / 04 / 05）

5 台 worker 必须完全一样：任何构建落到任何一台都能跑。Jenkins 节点 `155`（原 `test-host`）已下线，构建只在这 5 台上。

## 1. 标准

| 项 | 要求 |
|---|---|
| label | `build linux go php`；宿主 SSH `hadoop`；agent 容器 `jenkins-agent`（workdir `/home/hadoop/jenkins-agent/work`） |
| 主机 | `worker-01`=`10.0.30.2`，`02`=`10.0.30.3`，`03`=`10.0.30.4`，`04`=`10.0.30.5`，`05`=`10.0.30.6`（155 `/etc/hosts`） |
| Docker 镜像加速 | 5 台 `/etc/docker/daemon.json` 的 `registry-mirrors` 同一份列表。Worker 不能直连 Docker Hub / gcr |
| buildx | 系统级插件（`/usr/libexec/docker/cli-plugins` 或 `/usr/local/lib/docker/cli-plugins`） |
| arm64 模拟 | 系统包 `qemu-user-static` + `binfmt-support`，重启不丢 |
| 编译镜像 | 各业务 Dockerfile 里的 `ARG GO_IMAGE`：现为 `golang:1.26.1`（spica-go）、`golang:1.27.4`（vega-api） |
| 运行 / 基础镜像 | `go-runtime:alpine3.20-r4-amd64` / `-arm64`；`php-ci:composer2-r1-amd64`；`php-runtime:8.5-fpm-nginx-amd64` / `-arm64` / `-jre17-amd64`；`php-runtime:8.5-hyperf-amd64` / `-arm64`；`node-build:26-bookworm-r1-amd64` / `-arm64`；`node-runtime:26-bookworm-slim-r1-amd64` / `-arm64`（Next，见下。deps 镜像不进基线） |
| 工具 | `curl` `git` `sha256sum` `gzip` `tar`（没有 python3，脚本用 sh / sed / grep） |
| 透明代理 | 宿主机运行 `mihomo.service`（`/home/linuxbrew/.linuxbrew/opt/mihomo/bin/mihomo -d /etc/mihomo`，`Meta` TUN `198.18.0.1/30`，DNS `198.18.0.2`，排除内网与 Tailscale 网段，国内直连）；`jenkins-agent` 容器内不配 `HTTP(S)_PROXY` 环境变量。`mac-01` 同样使用 `mihomo`（LaunchDaemon `com.moyoung.mihomo`） |
| 安装方式 | 一律系统级、持久，不用临时容器 |

镜像加速列表：

```text
https://docker.m.daocloud.io
https://dockerproxy.net
https://docker.1panel.live
https://docker.1ms.run
```

私有仓拉取使用独立临时 `DOCKER_CONFIG`，用完即删。agent 容器内 `/home/jenkins/.docker` 必须能被 `uid=1000` 写入。

## 2. 检查

脚本：`shared/jenkins-init/worker-baseline-check.sh`（只读，逐项输出 `OK` / `MISS`）。

什么时候跑：
- 新加 worker；
- 项目换 Go 版本（改了 `ARG GO_IMAGE`）或换基础镜像（含 node-build / node-runtime 烤好或升 `r2`）；
- 构建报「拉不到镜像」「exec format error」。

## 3. Node 基础镜像

Next 对照 Go/PHP：`node-build`（编译器）+ `node-runtime`（slim）。做法、标签、什么时候重烤、业务 Dockerfile 样板在 `方案-Next基础镜像.md`。

这些镜像还没推进火山仓之前，检查脚本里对应条目是 `MISS`，不要当成 worker 缺包。`<项目>-deps` 跟着 lockfile 走，不进这张表。
