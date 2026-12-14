# build worker 标准（worker-01 / 02 / 03 / 04 / 05）

> 更新：2026-12-09。5 台 worker 必须**完全一样**：任何构建落到任何一台都能跑。  
> 2026-12-09：重新纳入 `worker-01`（`10.0.30.2`），下线 Jenkins 节点 `155`（原 `test-host`，不再出现在「构建执行状态」）。  
> 以前缺东西的原因：worker 是不同时间手工装的，没有标准和检查。worker-04 原是部署跳板，后来才进 build 池，漏了镜像加速（11-30 也缺过 arm64 模拟器）。本地 golang 镜像只是「跑过哪个项目就留下哪个」的缓存。

## 1. 标准

| 项 | 要求 |
|---|---|
| label | `build linux go php`；宿主 SSH `hadoop`；agent 容器 `jenkins-agent`（workdir `/home/hadoop/jenkins-agent/work`） |
| 主机 | `worker-01`=`10.0.30.2`，`02`=`10.0.30.3`，`03`=`10.0.30.4`，`04`=`10.0.30.5`，`05`=`10.0.30.6`（155 `/etc/hosts`） |
| Docker 镜像加速 | 5 台 `/etc/docker/daemon.json` 的 `registry-mirrors` **同一份列表**（以 worker-05 为准）。Worker 不能直连 Docker Hub / gcr |
| buildx | 系统级插件（`/usr/libexec/docker/cli-plugins` 或 `/usr/local/lib/docker/cli-plugins`） |
| arm64 模拟 | 系统包 `qemu-user-static` + `binfmt-support`，重启不丢 |
| 编译镜像 | 各业务 Dockerfile 里的 `ARG GO_IMAGE`：现为 `golang:1.26.1`（spica-go）、`golang:1.27.4`（vega-api） |
| 运行 / 基础镜像 | `go-runtime:alpine3.20-r4-amd64` / `-arm64`；`php-ci:composer2-r1-amd64`；`php-runtime:8.5-fpm-nginx-amd64` / `-arm64` / `-jre17-amd64`；`php-runtime:8.5-hyperf-amd64` / `-arm64`；`node-build:26-bookworm-r1-amd64` / `-arm64`；`node-runtime:26-bookworm-slim-r1-amd64` / `-arm64`（Next，见下。deps 镜像不进基线） |
| 工具 | `curl` `git` `sha256sum` `gzip` `tar`（没有 python3，脚本用 sh / sed / grep） |
| 安装方式 | 一律系统级、持久，不用临时容器 |

## 2. 检查

脚本：`shared/jenkins-init/worker-baseline-check.sh`（只读，逐项输出 `OK` / `MISS`）。

什么时候跑：
- 新加 worker；
- 项目换 Go 版本（改了 `ARG GO_IMAGE`）或换基础镜像（含 node-build / node-runtime 烤好或升 `r2`）；
- 构建报「拉不到镜像」「exec format error」。

## 3. 2026-12-03 实查（当时 02～05）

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

补齐后 02～05 每一项都是 OK。镜像加速列表都是：

```text
https://docker.m.daocloud.io
https://dockerproxy.net
https://docker.1panel.live
https://docker.1ms.run
```

<<<<<<< HEAD
## 4. 2026-12-09：worker-01 重新入池 / 下线节点 155

| 项 | 结果 |
|---|---|
| Jenkins 节点 `worker-01` | 新建，label `build linux go php`，3 executors；agent 容器原 secret 仍可用，已在线 |
| 基线 | `daemon.json` 镜像加速对齐 05（保留 nvidia runtime）；补拉 `golang:1.26.1`、php-runtime amd64/arm64；基线检查全 OK。备份 `/etc/docker/daemon.json.bak-20261209T022157Z` |
| Jenkins 节点 `155` | 已删除；`jenkins-agent-test` 容器、`/etc/cron.d/jenkins-agent-keepalive` 及 `/home/hadoop/jenkins-agent` 已清理。节点备份已归档至 155 `/data/backups/jenkins/nodes-20261209T022039Z` |
| martechmng-be | 流水线里 `node('test-host')` → `node('build')`（webhook 解析分支）；线上 `config.xml.bak-remove-test-host-*` |

## 5. 2026-12-10：5 台 worker 镜像拉齐与 `dockerTest.groovy` 修复

- **问题**：`worker-01`、`02`、`03`、`05` 的 agent 容器内 `/home/jenkins/.docker` 属主为 `root`，`uid=1000(jenkins)` 无法写 `config.json`；而 `vars/dockerTest.groovy` 拉私有仓（`*.cr.volces.com`）时未隔离 `DOCKER_CONFIG` 且 `docker login ... || true` 吞掉了写权限报错，导致本地没缓存 `php-ci` 的 `worker-01` 和 `worker-02` 在 `phact` / `proxima` 测试阶段报 `pull access denied`。
- **修复**：
  1. 155 共享库 `vars/dockerTest.groovy`（提交 `2881103`，回退标签 `pre-dockertest-config-20261210`）改为使用独立临时目录 `DOCKER_CONFIG="$(mktemp -d)"` 登录与拉取私有镜像，用完即删；同步回本仓快照。
  2. 补齐 `worker-01`～`05` 本地全部 10 个基础/CI 镜像（含 `golang:1.26.1`、`1.27.4`、`go-runtime:alpine3.20-r4-{amd64,arm64}`、`php-ci:composer2-r1-amd64`、`php-runtime:8.5-fpm-nginx-{amd64,arm64,jre17-amd64}`、`php-runtime:8.5-hyperf-{amd64,arm64}`），并验证 5 台的 `--platform linux/arm64` 仿真均返回 `aarch64`。
  3. 同步更新 [`shared/jenkins-init/worker-baseline-check.sh`](../jenkins-init/worker-baseline-check.sh)，将 `php-ci`、`jre17`、`hyperf` 纳入检查项；5 台 worker 执行均全部 `OK`。

## 4. Node 基础镜像（2026-12-07）

Next 对照 Go/PHP：`node-build`（编译器）+ `node-runtime`（slim）。做法、标签、什么时候重烤、业务 Dockerfile 样板在 `方案-Next基础镜像.md`。

检查脚本里这 4 条在 **r1 推进火山仓之前是 MISS，预期如此**，不要当成 worker 缺包。`<项目>-deps` 跟着 lockfile 走，不进这张表。
