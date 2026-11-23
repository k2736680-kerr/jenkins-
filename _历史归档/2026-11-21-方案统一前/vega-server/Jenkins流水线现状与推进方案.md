# Jenkins 流水线现状与推进方案（vega-server 正式服）

> 核对时间：2026-11-20 下午。数据来自 155 上 Jenkins 容器的构建日志、任务配置，以及 10.0.10.14 的只读检查。
> 登录与取数方式见 `shared/docs/访问凭据与登录方式.md`，复用脚本思路见 `shared/scripts/remote.ps1`。
> **所有结论都标注了证据来源；没有验证的写明「未验证」。**
> 现行要求和「为什么不能改回去」见 [Jenkins接入方案-正式服.md](Jenkins接入方案-正式服.md)。本文只记录核对结果和主机问题。

---

## 1. 结论（先看这里）

1. **流水线本身已经接近可用。** 最近 #58、#59、#60 三次构建，CI、构建 arm64 镜像、推送广州仓库、人工审批、拉镜像到 14 都通过了。
2. **三次都死在同一处：正式服 `compose up` 时 runc 启动失败。** 这是 14 这台主机的问题，不是流水线、镜像或代码的问题。
3. **线上 vega-server 现在是停的。** 11-20 05:28 的发布把旧容器删了，新容器没起来。`:19999` 无人监听。
4. 修好主机后，流水线还有一处会让图片 404 的缺口：共享库的 compose 模板没有 `uploads` 挂载。

---

## 2. Jenkins 任务实际配置

位置：`moyoung-service/vega/vega-server`。脚本写在任务配置里（不是仓库里的 Jenkinsfile），内容与 `定稿/vega-server-prod.Jenkinsfile` 一致。

| 参数 | 实际值 |
|---|---|
| 共享库 | `@Library('jenkins-library@master')`，调用 `phpCdPipeline` |
| 业务仓 | `git@github.com:mario-moyoung/vega-server.git`，凭据 `git-mario` |
| 基础镜像 | `moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64`（`runtimeImage`） |
| 应用镜像 | `moyoung-cn-guangzhou.cr.volces.com/service/vega-server:<sha>-b<构建号>-linux-arm64` |
| Dockerfile 目录 | `docker/8.5-fpm` |
| 构建机 | `worker-03`（x86，跨编 arm64，使用预装 vendor） |
| 正式服 | `deploy@10.0.10.14`，凭据 `prod-deploy-ssh`，端口 `19999` |
| 健康检查 | `http://10.0.10.14:19999/admin/auth/login` |
| 迁表 | 关（`prodMigrate: false`） |
| 测试服 | 跳过（`skipTestDeploy: true`） |
| 首次切换 | `legacyContainers: 'vega-server vega-php vega-nginx'`、`allowNoRollbackFirstRun: true` |

任务参数：`BRANCH`（默认 main）、`TARGET`（空或 prod）、`VERIFY_ONLY`、`ACTION`。

---

## 3. 构建历史与失败原因

| 构建 | 时间（CST） | 结果 | 原因 | 状态 |
|---|---|---|---|---|
| #50 | 11-19 23:45 | 成功 | 仅 CI | — |
| #51 | 11-19 23:50 | 失败 | `pull access denied ... php-runtime`（没登录广州仓库） | 已修（r18g、r18j） |
| #52 | 11-20 03:08 | 失败 | `curl error 28` 下载 `jqhph/dcat-admin`（GitHub 超时），退出码 100 | 已绕开（预装 vendor，r18k 到 r18m） |
| #53 | 11-20 04:24 | 失败 | 镜像里没有 `vendor/autoload.php` | 已修 |
| #54 | 11-20 04:29 | 失败 | apt 装 nginx 时 `policy-rc.d denied execution of start` | 已处理 |
| #55 | 11-20 04:43 | 失败 | `Could not find credentials entry with ID 'prod-deploy-ssh'` | 凭据后来补上，现在存在 |
| #56 | 11-20 04:57 | 失败 | 退出码 2，部署脚本相关 | 已处理 |
| #57 | 11-20 05:03 | 失败 | 部署脚本 `Permission denied`（`/tmp` 挂了 noexec），退出码 126 | 已修（r18p，改用 bash 执行） |
| #58 | 11-20 05:08 | 失败 | **runc 起不来**，退出码 1 | **未修** |
| #59 | 11-20 05:16 | 失败 | 同上 | 未修 |
| #60 | 11-20 05:23 | 失败 | 同上 | 未修 |

镜像 b58、b59、b60 都已在 14 上拉取成功（2.23GB，arm64）。

---

## 4. 根因：14 上的 runc 被限制

**现象**

```
Error response from daemon: failed to create task for container: failed to create shim task:
OCI runtime create failed: unable to retrieve OCI runtime error (...log.json: no such file or directory):
runc did not terminate successfully: exit status 127
```

**在 14 上以 `deploy` 身份实测（只读）**

| 命令 | 结果 |
|---|---|
| `/usr/sbin/runc --version` | `error while loading shared libraries: libseccomp.so.2: cannot open shared object file: Permission denied` |
| `/sbin/runc --version` | 同上 |
| `/usr/bin/runc --version` | `runc version 1.3.4-0ubuntu1~24.04.1`，正常 |
| `/bin/runc --version` | 正常 |

- 两个文件的 md5 相同，都由 `runc` 包提供，只是路径不同。
- `libseccomp.so.2.5.5` 权限是 644，`dpkg -V libseccomp2` 校验通过，`ldd` 能解析。
- **同一份二进制，换路径就行，说明限制是按路径生效的。** 与之对应的是 `/etc/apparmor.d/runc`：`profile runc /usr/sbin/runc ...`，文件修改于 11-18 19:59，另有备份 `runc.bak-20261118`。
- 内核参数 `apparmor_restrict_unprivileged_userns = 1`。
- Docker 守护进程的 `PATH` 是 `/usr/local/bin:/sbin:/usr/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin`，`/usr/sbin` 在 `/usr/bin` 前面，所以它选中的是有问题的 `/usr/sbin/runc`。
- 守护进程日志里也有 `Failed to retrieve default runtime version ... exit status 127`，在 05:28 前后反复出现。

**判断（证据充分，但没有拿到最后一环）**

- 高度怀疑是 AppArmor 加载的 `runc` 配置与磁盘上的文件不一致。已加载配置我读不到，需要 root（`/sys/kernel/security/apparmor/profiles`）。
- 不知道是谁、何时改的。线索：11-20 01:32 到 02:55 之间机器重启了 8 次，14 上还留着 `systemd-smoke`、`supervisor-smoke` 两个测试镜像，应该是有人在排查 rootless 下的进程管理问题。
- 此前 r12 版本在 11-19 17:03 到 19:33 之间运行正常，问题出现在之后。

---

## 5. 与「好用的流水线」之间还差什么

按优先级：

| # | 项 | 说明 | 需要什么权限 |
|---|---|---|---|
| 1 | 修 14 的 runc 路径 | 见 §6 方案 A | `deploy` 即可 |
| 2 | 共享库 compose 模板补 `uploads` 挂载 | 14 上现行的 `docker-compose.yaml` 没有 `/data/volumes/vega-server/uploads:/var/www/html/public/uploads`，`override` 文件也是空的。不补则页面能开、历史图片全 404 | 共享库 PR |
| 3 | 共享库 `resources/php/` 同步成「纯 bash 单容器」 | 库里仍是 supervisor 版（`supervisord.conf`、`fatal-watchdog`），compose 模板头部写着「单容器 + supervisor」。`定稿/` 里是纯 bash `wait -n` 版 | 共享库 PR |
| 4 | 处理共享库 mirror 领先 90 个提交 | 线上 Jenkins 读的是 mirror，GitHub 上没有这些提交。需要先看内容，再决定是否推 PR | 155 `hadoop` 可读 |
| 5 | `composeTemplate` 参数 | 库里没有。目前模板随库里的 `resources/php/` 走，可以先不加 | — |
| 6 | 日志改造 | 见 `共享库`/`定稿` 的 A、B、C 项，等流水线跑绿再做 | — |

**不建议重写流水线。** 任务脚本和共享库已经覆盖 CI、构建、推送、审批、部署、回滚、钉钉通知，现在缺的只是主机修复和两处同步。

---

## 6. 推进方案

### 阶段 0：修主机（需要你确认后才动）

**方案 A（推荐，不需要 root）**：让 `deploy` 的 rootless Docker 守护进程优先使用 `/usr/bin/runc`。

```bash
# 在 14 上，以 deploy 执行
export XDG_RUNTIME_DIR=/run/user/$(id -u)
cp -p ~/.config/systemd/user/docker.service ~/.config/systemd/user/docker.service.bak-$(date +%Y%m%d-%H%M)
# 把 Environment=PATH=... 改成 /usr/bin 排在 /usr/sbin 前面：
#   Environment=PATH=/usr/local/bin:/usr/bin:/bin:/usr/local/sbin:/usr/sbin:/sbin
systemctl --user daemon-reload
systemctl --user restart docker
```

验证（不碰业务容器）：

```bash
docker run --rm --entrypoint php moyoung-cn-guangzhou.cr.volces.com/service/vega-server:b3c3ab6-r12-php85-arm64 -v
```

- 影响：只重启 `deploy` 的 rootless 守护进程。现在没有运行中的业务容器，宝塔 `:80` 不受影响。
- 回滚：恢复 `.bak` 文件，再 `systemctl --user restart docker`。

**方案 B（需要 root，找运维）**：查明 `/etc/apparmor.d/runc` 加载状态，重载配置。更彻底，但我拿不到 root。

### 阶段 1：恢复线上（确认后执行）

- 14 上 `current-image` 记录的是 `...r12-php85-arm64`，镜像还在本地。
- 先修好阶段 0，然后把线上恢复到 r12，并补上 `uploads` 挂载，让页面和图片先回来。
- 具体做法是用 `docker-compose.override.yaml` 写镜像和挂载，不改基础 compose。

### 阶段 2：共享库同步（走 GitHub PR）

- 把 `定稿/` 的 `start-container`、`php-fpm.conf`、`nginx.conf`、`default.conf`、`docker-compose.tpl.yaml`（含 `uploads`）、`image-deploy.sh` 同步进 `resources/php/`。
- 删除库里的 `supervisord.conf`、`fatal-watchdog`。
- 先看清楚 mirror 领先的 90 个提交是什么，再决定是整体推还是挑选。

### 阶段 3：跑流水线

1. `BRANCH=main VERIFY_ONLY=true`：只跑 CI，确认不碰机器。
2. `BRANCH=main TARGET=prod`：完整发布，审批后部署。
3. 验收：`:19999/admin/auth/login` 返回 200，历史图片 200，宝塔 `:80` 正常，`current-image` 更新。

### 阶段 4：流水线跑绿之后再做

- 日志：停止信号（php-fpm 改 `QUIT`，加 `stop_grace_period`）、`log_limit`、JSON 格式、Collector 采集（14 上已有 `otelcol-contrib`，配置要 root 才能读）。
- 清理：14 上旧的 `/data/logs/vega-server`、`/etc/logrotate.d/vega-api`（确认无关后再删）。
- 把 `/tmp/prodkey` 放到不会丢的位置。

---

## 7. 未验证项

| 项 | 说明 |
|---|---|
| AppArmor 已加载的 `runc` 配置内容 | 需要 root 才能读 |
| 谁改了 AppArmor 配置、什么时候改的 | 只知道磁盘文件 11-18 19:59 修改过 |
| 方案 A 实际能否解决 | 路径实测支持这个判断，但没有在 14 上真正改过 |
| 14 上 Collector 采集了什么 | 配置文件 `deploy` 读不到 |
| mirror 领先的 90 个提交的内容 | 还没看 |
| 文件夹级别的 Jenkins 凭据 | 只查了系统全局凭据 |


## 执行记录 2026-11-20 17:40 CST

- 14 上 ~/.config/systemd/user/docker.service 的 PATH 改为 /usr/local/bin:/usr/bin:/usr/sbin:/bin:/sbin（备份 docker.service.bak-20261120），重启用户级 docker。docker run 验证通过。
- override 增加 uploads 挂载（备份 docker-compose.override.yaml.bak-20261120），镜像固定为 b60；:19999 /admin/auth/login 返回 200，uploads 图片目录可见。
- current-image 改为 b60。线上现为 supervisor 版。
- 注意：r12 镜像只有 php-fpm，没有 nginx，不能单容器使用。
- 回滚：还原两个 .bak 文件，daemon-reload，restart docker。
- 待办：用 Jenkins 跑 VERIFY_ONLY 与 TARGET=prod；共享库 PR（uploads 挂载、纯 bash 版）。

