# 交接文档 · vega-server 正式服发布（2026-11-20）

> **下一个 Agent / 同事请先读这份。**
> 更新：2026-11-20 15:40　｜　状态：**手工部署已全线验证通过，Jenkins 接入未完成**

> ## ⚠️ 2026-11-20 下午实测更正（以此为准）
>
> 下面正文是 15:40 的状态。随后核对 155 和 10.0.10.14 的实际情况，发现以下几处与正文不符：
>
> | 正文说 | 实际 |
> |---|---|
> | §0「当前线上在跑 r12，`:19999` 页面 200」 | **容器没有运行。** 11-20 05:28 的一次 Jenkins 发布（#60）删掉旧容器，新容器因 `runc exit 127` 没有起来。`:19999` 无人监听 |
> | §6.1「共享库缺 `runtimeImage` 等参数」 | 库里已有 `runtimeImage`、`hostGateway`、`legacyContainers`、`allowNoRollbackFirstRun`，HEAD 已是 `c7d27f5`（r18r）。只缺 `composeTemplate` |
> | §6.1 / §8「Jenkins 任务切到 `vega-server-prod.Jenkinsfile`」 | 任务已经在用同样内容的脚本，并且已跑过 #50 到 #60 |
> | §7「arm64 构建机待解决」 | 流水线已在 `worker-03` 上构建出 arm64 镜像并推送、拉取成功（b58 到 b60）。主要阻塞点不在构建 |
> | 共享库与定稿一致 | 库里 `resources/php/` 仍是 supervisor 版，compose 模板没有 `uploads` 挂载 |
>
> 根因、完整失败时间线和推进方案见 [Jenkins流水线现状与推进方案.md](Jenkins流水线现状与推进方案.md)。
> 登录路径见 [访问凭据与登录方式.md](../../shared/docs/访问凭据与登录方式.md)。

---

## 0. 30 秒速览

**已经跑通的：**

```
广州镜像仓库（基础层 8.5）→ 构建应用镜像 → 正式服 10.0.10.14:19999 → 页面 200 → 图片正常
```

**还没做的：**

```
Jenkins 流水线接入（共享库要补参数）
```

**当前线上在跑什么：**

| 项 | 值 |
|---|---|
| 镜像 | `moyoung-cn-guangzhou.cr.volces.com/service/vega-server:b3c3ab6-r12-php85-arm64` |
| PHP | 8.5.12 |
| 容器 | 单容器（nginx + php-fpm + 代码） |
| 端口 | `10.0.10.14:19999`（旁路，宝塔 `:80` 未动） |
| 形态 | **单容器**，不是双容器 |

---

## 1. 架构（冻结）

```
应用镜像 = nginx + php-fpm + 业务代码，全在一个容器
    │
    ├─ 对外 :80 → 宿主 :19999
    ├─ 容器内 nginx → FastCGI 127.0.0.1:9000 → php-fpm
    └─ 进程由 start-container 用 `wait -n` 管理
```

### 为什么是单容器

| 方案 | 判定 |
|---|---|
| **单容器（采用）** | 一个应用一个容器，统一网关做 HTTP 转发；部署简单 |
| 双容器（php + nginx 分开） | ❌ 每个 PHP 服务都要配一个 nginx 容器，运维负担重 |

### 为什么不用 supervisor / systemd

| 方案 | 判定 | 原因 |
|---|---|---|
| **纯 bash `wait -n`（采用）** | ✅ | 一个文件搞定，无额外依赖 |
| supervisor | ❌ | 两个进程不需要额外装包 + 配置 + watchdog |
| systemd | ❌ | **rootless Docker 下起不来**（拿不到 cgroup，RLIMIT_CORE 报错） |

`start-container` 满足 Docker 官方对多服务容器的三条要求：

1. **启动两个服务** — php-fpm 先起（background），nginx 后起
2. **监控两个服务** — `wait -n` 任一退出 → 容器退出 → Docker restart
3. **转发停止信号** — `trap shutdown TERM INT`，nginx 收 QUIT、php-fpm 收 TERM

---

## 2. 当前文件清单

### 2.1 `定稿/`（唯一执行依据）

| 文件 | 作用 | 进哪 |
|---|---|---|
| **[app.Dockerfile](定稿/app.Dockerfile)** | 应用镜像定义（r19 单容器） | **业务仓** `docker/8.5-fpm/Dockerfile` |
| [start-container](定稿/start-container) | 单容器入口，`wait -n` 管两进程 | 共享库 |
| [php-fpm.conf](定稿/php-fpm.conf) | FPM pool，监听 `127.0.0.1:9000` | 共享库 |
| [nginx.conf](定稿/nginx.conf) | nginx 主配置，日志走 stdout/stderr | 共享库 |
| [default.conf](定稿/default.conf) | Laravel 站点，`fastcgi_pass 127.0.0.1:9000` | 共享库 |
| [.dockerignore](定稿/.dockerignore) | 构建上下文排除 | 共享库 |
| [docker-compose.tpl.yaml](定稿/docker-compose.tpl.yaml) | 部署时渲染的 compose 模板 | 共享库 |
| [image-deploy.sh](定稿/image-deploy.sh) | 目标机部署脚本 | 共享库 |
| [host-init.sh](定稿/host-init.sh) | 目标机一次性初始化 | 手动执行 |
| [archive-changes.sh](定稿/archive-changes.sh) | 变更归档 | 手动执行 |
| [logrotate.conf.tpl](定稿/logrotate.conf.tpl) | 日志轮转模板 | 手动执行 |
| [vega-server-prod.Jenkinsfile](定稿/vega-server-prod.Jenkinsfile) | **正式服流水线（当前用这个）** | Jenkins 任务 |
| ~~[vega-server.Jenkinsfile](定稿/vega-server.Jenkinsfile)~~ | 旧版（含测试服阶段），**不要用** | — |

### 2.2 已归档的中间态（不要参考）

```
_历史归档/2026-11-20-废弃中间态/
├── supervisord.conf          ← 已改用纯 bash
├── fatal-watchdog            ← 同上
├── app-nginx.service         ← systemd 不可用
├── app-php-fpm.service       ← 同上
├── journald-forward.conf     ← 同上
├── start-php-fpm             ← 双容器时代
└── start-nginx               ← 同上
```

---

## 3. 关键决策与踩过的坑

### 3.1 必须用广州仓库

| 仓库 | 实测速度 | 结论 |
|---|---|---|
| 新加坡 `moyoung-ap-southeast-1...` | **136 KB/s**（468MB 要 47 分钟） | ❌ 不用 |
| **广州 `moyoung-cn-guangzhou...`** | **5.8 MB/s**（468MB 约 80 秒） | ✅ 用这个 |

正式服在国内（深圳），跨国际链路极慢。

### 3.2 必须 PHP 8.5

`composer.lock` 里 `symfony/css-selector v8.1.0` 要求 `php >= 8.4.1`。

- 用 8.2 → 必须加 `--ignore-platform-req=php`（临时手段）
- **用 8.5 → 平台检查正常通过**，且与现网正式服版本一致

基础镜像：`php-runtime:8.5-fpm-arm64`（digest `a775d897...`）

### 3.3 nginx 必须传 `HTTP_HOST` 和 `SERVER_PORT`

**症状**：页面能开但没有样式（裸 HTML）。

**根因**：Laravel 生成静态资源 URL 时丢端口：

```
错误：http://127.0.0.1/vendor/xxx.css     ← 请求 :80，失败
正确：http://10.0.10.14:19999/vendor/xxx.css
```

**解法**（已写进 `default.conf`）：

```nginx
fastcgi_param HTTP_HOST   $http_host;
fastcgi_param SERVER_PORT $server_port;
```

### 3.4 uploads 必须单独挂载

**这是最容易漏的一条。**

代码里文件落点是 `public_path('uploads')`，**不是** `storage/app/public`：

```php
// config/filesystems.php
'public' => [
    'root' => public_path('uploads'),           // /var/www/html/public/uploads
    'url'  => env('APP_URL') . "/uploads",
],
```

现网历史图片 7.3GB / 31,928 个文件，在宝塔目录 `/www/wwwroot/vega-server/public/uploads/`。

已迁到 `/data/volumes/vega-server/uploads/`，compose 必须挂：

```yaml
- /data/volumes/vega-server/uploads:/var/www/html/public/uploads
```

**漏了这行 → 页面能开、图片全 404。**

### 3.5 Dockerfile `COPY` 路径必须与目录名一致

踩过两次：

- `docker/8.2/` → 实际目录 `docker/8.2-fpm/` → COPY failed
- `docker/8.2-fpm/` → 目录改名 `8.5-fpm/` 后没同步 → COPY failed

**现在统一：`docker/8.5-fpm/`**

### 3.6 构建必须带代理

`docker build` 时若不带 `HTTP_PROXY`，`composer install` 会卡死（10 分钟无进展）。

```bash
--build-arg HTTP_PROXY=http://10.0.30.155:17887 \
--build-arg HTTPS_PROXY=http://10.0.30.155:17887
```

### 3.7 rootless Docker 的 `DOCKER_HOST`

正式服 deploy 用户必须显式设：

```bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
```

非交互 SSH 不会自动带，不设 `docker info` 直接失败。

---

## 4. 正式服当前状态

### 4.1 目录

```
/data/stacks/vega-server/          属主 deploy:deploy
├── docker-compose.yaml            部署脚本生成
├── docker-compose.override.yaml   手改放这里（部署不碰）
├── .env                           600，不进 git
└── current-image                  600，回滚依据

/data/volumes/vega-server/
├── framework/                     cache/sessions/views
├── bootstrap-cache/
├── app-uploads/                   storage/app
└── uploads/                       ★ 7.3GB / 31,928 文件

/data/logs/vega-server/
├── app/
└── nginx/
```

### 4.2 当前容器

```
vega-server  单容器（nginx + php-fpm）
  镜像：vega-server:b3c3ab6-r12-php85-arm64
  端口：19999:80
```

### 4.3 `.env` 关键项

```dotenv
APP_ENV=production
APP_DEBUG=false
APP_URL=http://10.0.10.14:19999     ← 切域名时要改
DB_HOST=10.0.10.15
DB_DATABASE=vega
ATRIA_ENABLE=0                       ← IP 访问需关；切域名后改回 1
FILESYSTEM_DRIVER=local
JENKINS_DISK="qiniu"
ALI_CDN="https://qn-hscdn2.moyoung.com/"
```

---

## 5. 手工发布流程（已验证可用）

```bash
# ── 1. 构建机（当前是正式服自己，见 §7）──
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

docker build \
  --network=host \
  --build-arg RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64 \
  --build-arg HTTP_PROXY=http://10.0.30.155:17887 \
  --build-arg HTTPS_PROXY=http://10.0.30.155:17887 \
  -f docker/8.5-fpm/Dockerfile \
  -t moyoung-cn-guangzhou.cr.volces.com/service/vega-server:<sha>-r<N>-php85-arm64 .

docker push moyoung-cn-guangzhou.cr.volces.com/service/vega-server:<sha>-r<N>-php85-arm64

# ── 2. 正式服部署 ──
bash /tmp/image-deploy.sh
# 环境变量由 Jenkins 注入，见 §6
```

### 5.1 健康检查 11 项（已验证）

```
① php 容器运行
② 容器内 PHP 版本 = 8.5
③ 关键扩展 10/10（grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql）
④ HTTP /admin/auth/login → 200/301/302
⑤ 页面标题含 vega
⑥ CSS 可访问 → 200
⑦ uploads 图片可访问 → 200
⑧ uploads 写入落盘
⑨ 无 fatal/exception
⑩ 宝塔 :80 未受影响
⑪ current-image 成功后写入
```

---

## 6. Jenkins 接入（未完成，下一步）

### 6.1 缺口

共享库 `jenkins-library` 当前 commit `9eb6330`，`phpCdPipeline` **缺少这些参数**：

| 参数 | 作用 | 正式服值 |
|---|---|---|
| `runtimeImage` | 显式传基础镜像 | `...php-runtime:8.5-fpm-arm64` |
| `composeTemplate` | compose 模板路径 | 定稿模板 |
| `hostGateway` | 宿主真实 IP | `10.0.10.14` |
| `legacyContainers` | 首次切换清旧容器 | `vega-server vega-php vega-nginx` |
| `allowNoRollbackFirstRun` | 首次不回滚 | `true` |

**另外两处行为要改：**

| 位置 | 现状 | 要求 |
|---|---|---|
| `materializeVegaDockerContext` | 无条件覆盖业务仓文件 | **业务仓优先，没有才用库的** |
| `docker build` | 无 `RUNTIME_IMAGE` | 加 `--build-arg RUNTIME_IMAGE=` |

### 6.2 只部署正式服（当前阶段）

`vega-server-prod.Jenkinsfile` 已按此写：

```
BRANCH=main VERIFY_ONLY=true → 只 CI
BRANCH=main TARGET=prod      → CI → 构建 arm64 → 推广州仓库 → 审批 → 部署正式服
```

**不接测试服 10.0.80.214。**

### 6.3 凭据（都已存在）

| ID | 用途 |
|---|---|
| `git-mario` | 拉 vega 仓 |
| `volcengine-registry` | 推广州仓库 |
| `prod-deploy-ssh` | SSH 到 `10.0.10.14` |
| `dingtalk-webhook` | 通知 |

### 6.4 共享库改动方式

**不要直接改服务器 mirror** —— 每 15 分钟有 cron 回写 GitHub，会绕过 PR。

正确做法：GitHub `Ad-Quanta/jenkins-library` 提 PR。

---

## 7. 待解决：arm64 构建机

**当前是「在正式服上构建」，这是临时手段，不是长期方案。**

| 方案 | 状态 | 说明 |
|---|---|---|
| **正式服自建（当前）** | ⚠️ 临时 | 污染生产、安全边界消失、抢资源 |
| mac mini `10.0.33.68` | 🔧 待修 | 原生 arm64 最快，但 DNS 解析成 Clash fake-ip（`198.18.0.6`），拉不了广州仓库。需改 `daemon.json` 的 `no-proxy` 移除 `*.volces.com` |
| worker-01~05 | ⏳ 未验证 | x86 跨编 arm64 走 qemu，预计 10-20 分钟。155 拉广州镜像曾卡住 |

**目标**：Jenkins 跑通后，构建迁到 worker 或 mac，正式服只 `docker pull` + `compose up`。

---

## 8. 下一步做（按顺序）

```
① 业务仓提交 docker/8.5-fpm/Dockerfile（只需要这一个文件）
② 共享库 PR：补 runtimeImage / composeTemplate / hostGateway / legacyContainers
③ 共享库 PR：materialize 改成业务仓优先
④ 共享库 PR：替换 image-deploy.sh 为定稿版
⑤ 共享库 PR：新增 resources/php/{start-container,php-fpm.conf,nginx.conf,default.conf}
⑥ Jenkins 任务切到 vega-server-prod.Jenkinsfile
⑦ VERIFY_ONLY=true 验证 CI
⑧ TARGET=prod 完整发布一次
⑨ 验收 11 项健康检查
⑩ 解决 arm64 构建机（mac 修 DNS 或 worker 验证 qemu 速度）
⑪ 稳定后清理业务仓旧 docker 目录（7.4 / 7.4-prod / 8.0 / 8.1）
```

---

## 9. 不要做的事

| 禁止 | 原因 |
|---|---|
| 不用新加坡仓库 | 136 KB/s，太慢 |
| 不用 PHP 8.2 | lock 要求 8.4.1+ |
| 不装 supervisor / systemd | 一个太重，一个跑不起来 |
| 不拆双容器 | 每个服务一个 nginx 容器，运维负担重 |
| 不直接用 `docker/8.2-fpm/` 旧名 | 已改名 `8.5-fpm` |
| 不手改 `/data/stacks/*/docker-compose.yaml` | 部署时被覆盖，手改写 override |
| 不直接改共享库 mirror | 有 cron 回写，绕过 PR |
| 不动宝塔 `:80` | 现网在跑 |
| 不删除 `/data/volumes/vega-server/uploads/` | 7.3GB 历史图片 |
| 不在正式服长期构建 | 临时手段，见 §7 |

---

## 10. 快速自检（接手 5 分钟）

> **登不进机器先看 [`shared/docs/访问凭据与登录方式.md`](../../shared/docs/访问凭据与登录方式.md)** —— 里面写了每台机器怎么登、凭据在哪。

```bash
# 0. 权限链路（最重要，5 条全过才开始）
#    详见 访问凭据与登录方式.md §7

# 1. 正式服能连（必须经 155 的 Jenkins 容器跳）
ssh kerr@10.0.30.155 "docker exec jenkins ssh -i /tmp/prodkey \
  -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 'uname -m'"          # 期望 aarch64

# 2. 容器在跑
ssh kerr@10.0.30.155 "docker exec jenkins ssh -i /tmp/prodkey \
  -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 'export XDG_RUNTIME_DIR=/run/user/\$(id -u); \
  export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock; \
  docker ps --filter name=vega-server'"

# 3. 页面正常
curl -s -o /dev/null -w '%{http_code}\n' http://10.0.10.14:19999/admin/auth/login   # 期望 200

# 4. PHP 版本（同上跳板）
#    docker exec vega-server php -v | head -1     期望 8.5.x

# 5. 图片正常
curl -s -o /dev/null -w '%{http_code}\n' \
  http://10.0.10.14:19999/uploads/<任一图片路径>   # 期望 200

# 6. 广州仓库有镜像
docker manifest inspect moyoung-cn-guangzhou.cr.volces.com/service/vega-server:b3c3ab6-r12-php85-arm64
```

---

## 11. 文档地图

| 想知道 | 读 |
|---|---|
| **能不能登进机器** | **[访问凭据与登录方式.md](../../shared/docs/访问凭据与登录方式.md)** |
| **接手第一份** | **本文** |
| 每个文件干什么 | [一次发布到底发生了什么.md](一次发布到底发生了什么.md) |
| 目录/挂载/端口标准 | [标准-目录挂载端口日志备份.md](../../shared/docs/标准-目录挂载端口日志备份.md) |
| 整体方案与验收 | [方案定稿-PHP分层镜像与Jenkins发布.md](方案定稿-PHP分层镜像与Jenkins发布.md) |
| 为什么这么设计 | [方案推演报告-r2.md](方案推演报告-r2.md) |
| Jenkins 怎么接 | [Jenkins接入方案-正式服.md](Jenkins接入方案-正式服.md) |
| 共享库改什么 | [共享库改动清单-r7.md](共享库改动清单-r7.md) |
