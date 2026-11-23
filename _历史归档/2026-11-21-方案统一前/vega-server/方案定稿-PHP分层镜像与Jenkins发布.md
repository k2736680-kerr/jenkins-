# 方案定稿 · PHP 分层镜像与 Jenkins 发布（vega-server）

> **定稿日期：2026-11-19　｜　版本：r3（手改可保留 + 逐步讲解）**
> **状态：冻结。本文与 `定稿/` 目录下的成品文件是唯一执行依据。**
> 与任何旧文档冲突时，以本文为准（旧文档：`PHP应用镜像方案.md`、`vega-server发布流程.md`、`vega-server接入说明.md`、`_lib_patch/vega-server/docker/8.2-*`）。
> 演进依据：[方案推演报告-r2.md](方案推演报告-r2.md)（9 个缺陷）、[方案逐步讲解-r3.md（逐步作用说明）。
> 范围：**只定方案，不含任何构建/部署操作**。所有构建、推送、上机由你方执行。

---

## 0. 定稿了什么，冻结了什么

### 0.1 五条冻结结论

| # | 结论 | 不可再议 |
|---|---|---|
| 1 | **镜像分两层**：`php-runtime` 基础层 + 业务层 | 是 |
| 2 | **基础层必须在原生架构构建**，禁止 qemu 跨编 | 是 |
| 3 | **基础层 tag 带架构后缀**（`8.2-fpm-<arch>`），禁 `latest` | 是 |
| 4 | **容器内统一 root 运行**，rootless 映射为宿主 `deploy` | 是 |
| 5 | **nginx 与 php-fpm 同容器**（一应用一容器；网关统一转发） | 是 |

### 0.2 从「昨晚现场」修正过来的四条

昨晚是边试边改，脚本和手工操作已经分叉。定稿按下面统一：

| 项 | 昨晚现场 | 定稿 |
|---|---|---|
| 镜像层数 | 单层（Ubuntu+PPA 一次装完） | **两层**（基础层复用） |
| 构建架构 | x86 + qemu 跨编 arm64（40–90 分钟） | **原生构建**（amd64 用 worker，arm64 用 mac-arm64） |
| nginx | 曾试过分容器 / systemd | **与 php-fpm 同容器 + supervisor**（rootless 上 systemd 不可用） |
| 日志挂载 | 脚本挂 `/var/log/nginx`，镜像写 `/data/logs/nginx`（不一致） | **取消文件日志挂载**；stdout/stderr → Docker → OTel |
| `host.docker.internal` | `host-gateway`（rootless 下失效） | 脚本自动探测宿主 IP 写入 |
| `DOCKER_HOST` | 手工 export | 脚本自动探测 rootless socket |

### 0.3 r2 修订（推演发现，必须遵守）

| # | 修订 | 原因 |
|---|---|---|
| 1 | 业务层 `FROM` 用**显式传入的 `RUNTIME_IMAGE`**（带架构后缀） | `TARGETARCH` 在非 BuildKit 下静默取 amd64，会产出架构错的镜像 |
| 2 | 增加 `app-uploads` 卷，php 可写、nginx 只读 | `storage/app` 不挂则上传文件重建即丢；nginx 不挂则附件 404 |
| 3 | 镜像内建 `public/storage` 软链 | 两容器文件系统独立，运行时建的链接对方看不见 |
| 4 | 入口脚本 `chown` 改为「写不进才改」 | 非 rootless 机器容器 root 是真 root，会夺走宿主目录属主 |
| 5 | 首次切换禁止自动回滚，另加旧容器清理 | 旧镜像是单容器形态，套新 compose 起不来；且端口会被占 |

### 0.4 r3 修订：手改不再丢失

**问题**：r2 里 compose 每次部署重写，运维手改的挂载/环境变量会被冲掉。

**解法**：引入 `docker-compose.override.yaml`，compose 原生合并机制。

```
/data/stacks/<p>/docker-compose.yaml            机器生成，每次重写（自愈 + 模板升级传播）
/data/stacks/<p>/docker-compose.override.yaml   人写，部署永不触碰（手改永久保留）
```

| 规则 | 说明 |
|---|---|
| 要改配置 → 写 override | 基础文件是机器的，改在那里会被覆盖 |
| 部署时自动检测基础文件被手改 | 与模板渲染结果比对，不一致则**归档 + 打 diff + 告警**，然后覆盖 |
| 首次部署自动创建 override 模板 | 带合并规则说明和示例，让人知道该往哪写 |
| `docker compose up` 无需额外参数 | 不引入 `--env-file`、不需要包装脚本 |

> **为什么不改成"只写一次"**：那样模板新增的挂载（如防数据丢失的 `app-uploads`）永远到不了老项目。
> 手改的保护靠 override，**不靠停止覆盖**。详见 [方案逐步讲解-r3.md 第 0 步。

---

## 1. 目标形态

```
                      ┌─────────────────────────────────────────┐
                      │  php-runtime:8.2-fpm-amd64 (基础层)      │
   原生 amd64 构建 ───►│  php-runtime:8.2-fpm-arm64               │
   (worker-01~05)     │  官方 php:8.2-fpm + 11 扩展 + composer   │
                      │  + nginx + 编译期断言                     │
   原生 arm64 构建 ───►│  低频变更，加扩展才重建                    │
   (mac-arm64)        └───────────────┬─────────────────────────┘
                                      │ FROM
                                      ▼
                      ┌─────────────────────────────────────────┐
                      │  vega-server:<sha>-b<no>[-架构]  (业务层)│
                      │  COPY 代码 + composer install            │
                      │  高频变更，每次发布都是新的                 │
                      └───────────────┬─────────────────────────┘
                                      │ docker push
                                      ▼
              火山仓库 moyoung-ap-southeast-1.cr.volces.com/service
                                      │
                    ┌─────────────────┴──────────────────┐
                    ▼                                     ▼
        测试服 10.0.80.214:8180                  正式服 10.0.10.14:19999
        amd64 · 普通 docker                      arm64 · rootless docker
        反代容器 develoment :81                  旁路端口，不动宝塔 :80
```

**一个应用 = 一个容器**（r16）：

```yaml
app:  image: vega-server:<tag>   entrypoint: start-container → supervisord
      # 容器内 supervisor 管 nginx + php-fpm
      # nginx → 127.0.0.1:9000 → php-fpm；:80 → 宿主 8180/19999
```

原因：单机多 PHP 应用时，不该「每个服务再挂一个 nginx 容器」；统一网关做 HTTP 转发即可。
入口用 **supervisor**（正式机 rootless 上 systemd 因 RLIMIT_CORE 起不来）：启动两服务、FATAL 退出容器、docker stop 转发信号。

---

## 2. 镜像规范

### 2.1 命名与 tag（冻结）

```
基础层：  <REG>/php-runtime:8.2-fpm-amd64      ← 测试服用
          <REG>/php-runtime:8.2-fpm-arm64      ← 正式服用

业务层：  <REG>/vega-server:<sha>-b<构建号>              ← amd64，测试服
          <REG>/vega-server:<sha>-b<构建号>-linux-arm64  ← arm64，正式服
```

| 规则 | 理由 |
|---|---|
| 基础层 tag **带架构后缀** | 一个 tag 一个架构，看得见、不会混 |
| 基础层升级用新 tag（如 `8.2-fpm2-arm64`） | 不原地覆盖，出问题能按 tag 回退 |
| 业务层必须带构建号 `b<no>` | 同一提交可能被多次构建，只按 sha 打 tag 会命中旧层 |
| 业务层必须带架构后缀（仅 arm64） | 防止 amd64 镜像被推给 arm64 机器 |
| 禁止 `latest` | — |

**基础镜像名由流水线显式传入**，Dockerfile 不自己推断架构：

| 环境 | `RUNTIME_IMAGE` 传什么 |
|---|---|
| 测试服 | `<REG>/php-runtime:8.2-fpm-amd64` |
| 正式服 | `<REG>/php-runtime:8.2-fpm-arm64` |

**为什么不搞 manifest、不用 `TARGETARCH`**：

```
平台在构建时就是已知常量 —— Jenkinsfile 里早就写死了 prodImagePlatform: linux/arm64。
既然部署时已经知道目标架构，直接传对应的镜像名就行了。

TARGETARCH 的问题：它是 BuildKit 内部变量，
                 不开 BuildKit 时静默取默认值 amd64，
                 会构建出"看起来正常但架构错"的镜像。

manifest 的问题：多一层间接。要先推两个单架构镜像，再合成 list，
              多一步、多一个可能忘的操作。
              而且它解决的是"Dockerfile 不知道自己要给哪个架构构建"的问题 ——
              这个问题本来不存在，因为流水线知道。
```

`<REG>` = `moyoung-ap-southeast-1.cr.volces.com/service`

### 2.2 构建矩阵（冻结）

| 目标 | 构建机 | 产出 tag | 预期 |
|---|---|---|---|
| 基础层 amd64 | worker-01~05（x86） | `php-runtime:8.2-fpm-amd64` | 5–8 分钟 |
| 基础层 arm64 | mac-arm64 `10.0.33.68` | `php-runtime:8.2-fpm-arm64` | 5–8 分钟 |
| 业务层 amd64 | worker（同架构） | `vega-server:<sha>-b<no>` | 30 秒–2 分钟 |
| 业务层 arm64 | x86 预装 vendor + qemu，或 mac 原生 | `vega-server:<sha>-b<no>-linux-arm64` | 3–8 分钟 |

> **禁止**：在 x86 上从头构建 `php-runtime` 的 arm64 版本。实测 40–90 分钟且多次超时（`pecl install grpc` 单个过 40 分钟未完）。

### 2.3 构建命令（你方执行，此处仅固化参数）

```bash
# ── ① 基础层：每个架构各打一次，之后长期复用
#     amd64 在 x86 worker 上：
cd <放 php-runtime.Dockerfile 的目录>
DOCKER_BUILDKIT=1 docker build \
  --build-arg HTTP_PROXY="$HTTP_PROXY" \
  --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  -f php-runtime.Dockerfile \
  -t $REG/php-runtime:8.2-fpm-amd64 .
docker push $REG/php-runtime:8.2-fpm-amd64

#     arm64 在原生 arm64 机器上（tag 换 8.2-fpm-arm64）：
DOCKER_BUILDKIT=1 docker build \
  --build-arg HTTP_PROXY="$HTTP_PROXY" \
  --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  -f php-runtime.Dockerfile \
  -t $REG/php-runtime:8.2-fpm-arm64 .
docker push $REG/php-runtime:8.2-fpm-arm64

# 没有 manifest 合成这一步 —— 两个 tag 各自独立使用
# 没有 manifest 合成这一步 —— 两个 tag 各自独立使用

# ── ② 业务层：测试服（amd64）
cd <业务仓根目录>
DOCKER_BUILDKIT=1 docker build \
  --network=host \
  --build-arg RUNTIME_IMAGE=$REG/php-runtime:8.2-fpm-amd64 \
  --build-arg HTTP_PROXY="$HTTP_PROXY" \
  --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  -f docker/8.2/Dockerfile \
  -t $REG/vega-server:<sha>-b<no> .
docker push $REG/vega-server:<sha>-b<no>

# ── ③ 业务层：正式服（arm64，在 x86 worker 上跨架构）
#    先在原生架构预装 vendor，再打目标平台
docker run --rm --network=host \
  -e HTTP_PROXY -e HTTPS_PROXY -e NO_PROXY -e COMPOSER_ALLOW_SUPERUSER=1 \
  -v "$PWD":/app -w /app \
  docker.m.daocloud.io/library/composer:2 bash -lc '
    composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/
    composer install --no-interaction --prefer-dist --no-dev \
      --optimize-autoloader --ignore-platform-reqs --no-progress'

DOCKER_BUILDKIT=1 docker build --platform linux/arm64 \
  --network=host \
  --build-arg RUNTIME_IMAGE=$REG/php-runtime:8.2-fpm-arm64 \
  --build-arg HTTP_PROXY="$HTTP_PROXY" --build-arg HTTPS_PROXY="$HTTPS_PROXY" \
  --build-arg PREBUILT_VENDOR=1 \
  -f docker/8.2/Dockerfile \
  -t $REG/vega-server:<sha>-b<no>-linux-arm64 .
```

> **基础镜像名怎么传（r4 修正）**：`app.Dockerfile` 写的是
> `ARG RUNTIME_IMAGE` + `FROM ${RUNTIME_IMAGE}`，没有默认值。
> 传错或没传 → 镜像找不到 → 构建立刻失败，**不会静默用错架构**。
>
> | 环境 | `RUNTIME_IMAGE` |
> |---|---|
> | 测试服 | `$REG/php-runtime:8.2-fpm-amd64` |
> | 正式服 | `$REG/php-runtime:8.2-fpm-arm64` |
>
> **为什么不用 manifest / TARGETARCH**：平台在部署时已确定（Jenkinsfile 里写死
> `prodImagePlatform: linux/arm64`），直接传对应镜像名即可，不需要 Docker 在构建期推断。

> ③ 的 `PREBUILT_VENDOR=1` 依赖两件事：
> a) `app.Dockerfile` 判断 `vendor/autoload.php` 已存在则跳过 `composer install`；
> b) **根目录 `.dockerignore` 不能排除 `vendor`**，否则预装的依赖进不了构建上下文。
> 业务仓本身 gitignore 了 `vendor`，CI 检出的干净上下文里不会有它，两者不冲突。

**补充参数**：`docker build` 还需三个 build-arg 才能走通代理：

```
--build-arg HTTP_PROXY --build-arg HTTPS_PROXY --build-arg NO_PROXY
```

（定稿版 Dockerfile 已用 `ARG` 接收，且只在 `RUN` 内生效，不写进镜像 `ENV`。）

### 2.4 基础层内容（冻结清单）

| 类别 | 内容 |
|---|---|
| 基础 | `docker.m.daocloud.io/library/php:8.2-fpm` |
| apt 包 | `curl git unzip tzdata pkg-config nginx` + 编译依赖（`libzip/libicu/libpng/libjpeg/libfreetype/libmagickwand/libxml2/libonig/libsodium/libpq/libssl/zlib`） |
| PHP 扩展 | `bcmath gd intl opcache pdo_mysql pdo_pgsql soap zip`（`docker-php-ext-install`） |
| PECL | `redis grpc imagick` |
| 工具 | `composer` |
| Web | `nginx`（供业务镜像的 nginx 角色复用，避免再拉一个 nginx 镜像） |
| 断言 | 上述 11 个扩展缺一个 → 构建失败 |
| 出口 | `WORKDIR /var/www/html`、`EXPOSE 9000`、`CMD ["php-fpm","-F","-R"]`（root 跑 FPM 必须 `-R`） |

**不清理 `lib*-dev`**：`apt purge --auto-remove` 会连带删掉运行时库（如 `libpq5`），导致 `pdo_pgsql` 失效。体积代价接受。

**不内置业务代码、不内置代理 ENV、不写死运行用户**。

### 2.5 加扩展的唯一正确姿势

```
所有项目都要  → 改 php-runtime.Dockerfile → 打 8.2-v2-<arch> → 业务仓按需切 FROM
只给一个项目  → 业务层 Dockerfile 里 RUN docker-php-ext-install（需重装 -dev 包）
```

不允许：直接改线上基础层 tag（如原地覆盖 `8.2-fpm-arm64`）。升级要打新 tag，如 `8.2-fpm2-arm64`。

---

## 3. 业务仓要提交什么（冻结 · 尽量少）

**业务仓 git 最少只需：**

```
vega-server/
├── docker/8.5-fpm/Dockerfile    ← 定稿/app.Dockerfile（项目可改的那一层）
└── Jenkinsfile                  ← 可选；也可只在 Jenkins 任务里指剧本
```

**其余运行文件不进业务仓**，由共享库在 `docker build` 前 `materialize` 落到 `docker/8.5-fpm/`：

```
start-container / supervisord.conf / fatal-watchdog
php-fpm.conf / nginx.conf / default.conf
根 .dockerignore（仓里没有才写入）
```

规则：**业务仓已有的文件不覆盖**；没有的才用库兜底。  
想个性化（改 nginx、改 pool）再把对应文件提交进业务仓即可。

**已废弃**：容器内 systemd、双容器入口、把整套 6～7 个文件强制提交进业务仓。

---

## 4. 服务器目录与挂载（冻结）

### 4.1 三棵树

```
/data
├── stacks/<项目>/              ← 部署配置，属主 deploy 755
│   ├── docker-compose.yaml     ← 机器生成，每次发布重写
│   ├── docker-compose.override.yaml  ← **手改写这里**，部署永不触碰
│   ├── .archive/compose/       ← 基础文件被手改时的自动归档
│   ├── .env                    ← deploy:deploy 600，不进镜像不进 git
│   └── current-image           ← deploy 600，回滚依据，仅成功后写
├── volumes/<项目>/             ← 持久数据，deploy:deploy 755
│   ├── framework/{cache,sessions,views}/
│   ├── bootstrap-cache/
│   └── app-uploads/            ← 上传的附件、导出文件
```

> **日志**：不建 `/data/logs/<项目>/`。应用与 nginx/php-fpm 走 stdout/stderr → Docker `json-file` → OTel。详见 [`标准-目录挂载端口日志备份.md`](../../shared/docs/标准-目录挂载端口日志备份.md) 第 4 部分。


其中 `volumes/<项目>/` 三个子目录，缺一不可：

| 子目录 | 挂到容器 | 说明 |
|---|---|---|
| `framework/{cache,sessions,views}/` | `storage/framework` | 会话、编译后的视图、缓存 |
| `bootstrap-cache/` | `bootstrap/cache` | Laravel 包发现缓存 |
| `app-uploads/` | `storage/app` | **用户上传的文件、导出、`public/storage` 的目标** |

### 4.2 挂载矩阵（冻结，以 `定稿/docker-compose.tpl.yaml` 为准）

| 宿主机 | 容器 | 容器内 | 读写 | 归属容器 |
|---|---|---|---|---|
| `/data/stacks/<p>/.env` | app | `/etc/app.env` | ro | app |
| `/data/volumes/<p>/framework` | app | `/var/www/html/storage/framework` | rw | app |
| `/data/volumes/<p>/bootstrap-cache` | app | `/var/www/html/bootstrap/cache` | rw | app |
| `/data/volumes/<p>/app-uploads` | app | `/var/www/html/storage/app` | rw | app |
| 端口 `PUBLISH_PORT` | app | `80` | — | app（容器内 nginx） |
| — | app | `9000` | **仅容器内** | php-fpm ← nginx FastCGI |

**不挂日志目录**（r15）：Laravel `LOG_CHANNEL=stderr`；nginx/php-fpm → stdout/stderr。

**代码不进挂载**：代码只在镜像里。宿主机不存在 htdocs 源码目录。

**`app-uploads`**：单容器内 nginx 与 php 同一文件系统，挂一份 rw 即可。**不挂则上传重建即丢。**

**`public/storage` 软链在镜像里建**（挂载覆盖 `storage` 后由入口脚本兜底再建）。

**`.env` 为什么两段式**：宿主保持 600 只读挂入 `/etc/app.env`（不用 `/run/...`，避免与 systemd 的 `/run` tmpfs 冲突），入口脚本以 root 复制成容器内 `/var/www/html/.env`（600）。

### 4.3 权限模型（冻结）

正式机是 rootless Docker（`deploy` uid 1005）：

```
容器内 uid 0 (root)       ──rootless 映射──►  宿主 deploy (1005)
容器内 uid 33 (www-data)  ──映射──►  1005+33 之类从属 uid
```

**定稿：容器内统一 root 跑**（`user: "0:0"` + `php-fpm -F -R` + pool `user=root`）。
→ 宿主目录一律 `deploy:deploy 755`，**不用 33:33，不用 777**，不为从属 uid 单独授权。

### 4.4 日志（冻结 · r15）

| 层 | 位置 | 留存 |
|---|---|---|
| 应用 + nginx + php-fpm | 容器 stdout/stderr | Docker `json-file` `50m×5`（短期） |
| 长期 | OTel Collector → 日志平台 | 平台策略 |
| 构建 | Jenkins 构建页 | `buildDiscarder(numToKeepStr:'20')` |

**取舍**：Docker 本地只做短期排查；采集故障期间被轮转删掉的日志无法补采。不挂 `/data/logs`，不配宿主 logrotate。

---

## 5. 部署流程（冻结）

`定稿/image-deploy.sh` 的确定性步骤，共 6 段：

```
0  探测 Docker：普通 socket → 失败则试 rootless /run/user/<uid>/docker.sock，自动 export DOCKER_HOST
   探测宿主 IP：作为 host.docker.internal 的真实地址（rootless 下 host-gateway 不可靠）
1  校验三目录存在；建 framework/{cache,sessions,views}、bootstrap-cache、
   app-uploads、logs/{app,nginx}
   校验 .env 存在且可读
2  本地有该 tag → 复用；否则 docker login + pull（PULL_TIMEOUT=900，SKIP_PULL=1 时跳过）
   读 current-image 作 PREV
   有 LEGACY_CONTAINERS → 先 docker rm -f 掉旧容器（否则端口冲突）
3  MIGRATE=1 → 用【新镜像】一次性容器跑 migrate，失败则 die（不切容器）
   走 MIGRATE_NETWORK（默认 bridge，能到 10.x 的 MySQL；库在 127.0.0.1 时用 host）
4  用模板生成 docker-compose.yaml（占位替换）
5  compose up -d --force-recreate --remove-orphans
   测试机：往反代容器 develoment 写 server 段，proxy_pass 指向探测到的宿主 IP + 8180
           nginx -t && nginx -s reload（失败只告警，不影响应用端口）
6  健康检查（应用端口 + 可选反代端口，200/301/302，60 次 ×2s）
   失败 → 视 PREV 可用性回滚：
            PREV 为空 / 等于当前镜像 / ALLOW_NO_ROLLBACK=1 → 跳过回滚，人工介入
            否则 → 回滚镜像（库表不回滚）
   成功 → .env 600、写 current-image、打印容器表、DEPLOY_OK
```

### 5.0 首次从旧方案切换（必须单独走一次）

旧方案是**单容器**（ngin+fpm 同体，容器名 `vega-server`），新方案是**双容器**（`<项目>-php` + `<项目>-nginx`）。直接发会碰到两个坑：

| 坑 | 现象 | 处理 |
|---|---|---|
| 端口被旧容器占 | `port is already allocated` | 传 `LEGACY_CONTAINERS="vega-server vega-php vega-nginx"` |
| 回滚套新结构起不来 | 旧镜像没有 `start-nginx`，回滚后 nginx 容器 exec 失败 | 清空/改名 `current-image`，并传 `ALLOW_NO_ROLLBACK=1` |

首次切换的推荐顺序：

```bash
# 目标机上，先备份上一版记录
mv /data/stacks/vega-server/current-image /data/stacks/vega-server/current-image.bak

# 然后带这两个参数发一次
LEGACY_CONTAINERS="vega-server" ALLOW_NO_ROLLBACK=1 bash /tmp/image-deploy.sh

# 确认页面正常、日志落地后，让脚本正常写 current-image（它自己会写）
# 之后再发就不需要这两个参数了
```

> 首次切换失败时**不会自动回滚**（因为旧镜像套不上新结构）。失败就得手工把 `current-image.bak` 恢复、用旧 compose 起回来。这是刻意的取舍：**自动回滚会产生更坏的结果**。

### 5.1 不可协商的四条

1. **迁表必须在切容器之前**，且失败不切。
2. **回滚只换镜像**，库表不自动降级。
3. **基础 compose 每次按模板重写**（自愈 + 模板升级传播）。
4. **手改一律写 `docker-compose.override.yaml`**，部署脚本永不触碰该文件。

> 第 3、4 条合起来才成立：只做第 3 条会丢手改；只做第 4 条会让模板升级到不了老项目。
> 在基础文件里手改不会被静默丢弃——部署时会检测、归档、并把 diff 打到日志，然后覆盖。

### 5.2 缓存预热（定稿明确不做在镜像里）

不在镜像里跑 `config:cache` / `route:cache`：`.env` 是运行时才有的，构建期缓存会把空值烤进去。

需要预热时，在 `compose up` **之后**单独执行：

```bash
docker exec <项目>-php php artisan optimize:clear
docker exec <项目>-php php artisan config:cache
docker exec <项目>-php php artisan route:cache
docker exec <项目>-php php artisan view:cache
```

是否纳入自动流程：**定稿阶段不纳入**，先保持人工，观察一个版本后再定。

---

## 6. Jenkins 任务配置（冻结）

### 6.1 任务定义

| 项 | 值 |
|---|---|
| 任务路径 | `moyoung-service/vega/vega-server` |
| 地址 | `http://10.0.30.155:39322/`（钉钉 OIDC） |
| 模板 | 共享库 `jenkins-library` 的 `phpCdPipeline` |
| 剧本 | `定稿/vega-server.Jenkinsfile` |
| 验证节点 | `label 'build'`（worker-01~05，x86） |
| 部署节点 | 同上（`deployLabel` 默认跟随） |
| 并发 | 同一任务串行（`disableConcurrentBuilds`） |
| 超时 | 30 分钟**无日志活动**（非墙钟） |

### 6.2 参数（任务里手工建这三个）

| 参数 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `BRANCH` | 字符串 | `main` | 仓库只有 `main`/`test` |
| `TARGET` | 字符串 | 空 | 空/`test` = 只到测试服；`prod` = 测发后等审批再发正式 |
| `VERIFY_ONLY` | 布尔 | `false` | `true` 只跑 CI，不碰任何机器 |

```text
BRANCH=main TARGET=          → CI → 自动发测试服
BRANCH=main TARGET=prod      → CI → 发测试服 → ⏸审批 → 发正式服
BRANCH=main VERIFY_ONLY=true → 只 CI
```

> 仓库没有 release 分支，所以正式/测试**只能靠 `TARGET` 区分**，不靠分支。这是刻意设计——分支推导在多分支并存时才可靠。

### 6.2.1 端口类参数（最容易配错，r2 已澄清）

| 模板参数 | 传给脚本 | 含义 | 测试服 | 正式服 |
|---|---|---|---|---|
| `publishPort` / `prodPublishPort` | `PUBLISH_PORT` | 应用 nginx 容器对外端口 | `8180` | `19999` |
| `deployHealthPort` / `prodHealthPort` | `PROXY_PORT` | **反代容器**端口，与 `PROXY_CONTAINER` 配套 | `81` | 留空 |
| — | `HEALTH_PORT` | 应用端口，**留空即等于 `PUBLISH_PORT`** | 留空 | 留空 |

**常见配错**：把 `deployHealthPort` 当成"健康检查端口"去填应用端口，或在正式机填了 `19999`。
- 测试服：`PROXY_CONTAINER=develoment` + `PROXY_PORT=81` → 两个端口都要通
- 正式服：`PROXY_CONTAINER` 与 `PROXY_PORT` 都留空 → 只探 `19999`

### 6.3 凭据（5 个，缺一不可）

| ID | 类型 | 用途 |
|---|---|---|
| `git-mario` | SSH Username with private key | 拉 `vega-server` |
| `volcengine-registry` | Username/Password | `docker login` 火山仓库 |
| `vega-test-ssh` | SSH key | `deploy@10.0.80.214` |
| `prod-deploy-ssh` | SSH key | `deploy@10.0.10.14` |
| `dingtalk-webhook` | Secret text | 部署通知 |

### 6.4 审批

- 审批人 = `env.PROD_RELEASERS`（缺省 `admin`），与 Role Strategy 的 `prod-release` 角色一致。
- `ProdRelease` 权限**必须同时给 `Item/Build`**，否则审批按钮点不动（Jenkins `canSubmit()` 先查 Build）。
- 审批阶段 `agent none`，**不占执行位**，多个服务可同时等人审批。
- 超时 `approvalHours=8` 小时。

### 6.5 通知（钉钉，四次触发）

| 时机 | 卡片要点 |
|---|---|
| 测试服部署成功 | 目标、主机、方式、镜像、迁表是否执行、分支、版本、提交说明 |
| 正式服部署成功 | 目标、主机、端口、镜像、批准人、迁表 |
| 失败 | 阶段（CI/部署）、分支、版本、原因提示（迁表失败=未切容器；健康检查失败=已回滚镜像，表不回滚） |
| 取消 | 分支、版本、未继续 |

---

## 7. 共享库需要补的能力（定稿要求，你方实施）

当前 `phpCdPipeline` 不支持本方案的三个新参数。**必须补，否则新方案跑不起来**：

| 新参数 | 加在哪 | 作用 |
|---|---|---|
| `runtimeImage` | `runPhpImageDeploy` 的 `docker build` 参数 | 传 `--build-arg RUNTIME_IMAGE=<完整镜像名>`；测试服传 `8.2-fpm-amd64`，正式服传 `8.2-fpm-arm64` |
| `composeTemplate` | `runPhpImageDeploy` 的 scp 列表 | 把 `定稿/docker-compose.tpl.yaml` 推到目标机 `/tmp/` |
| `hostGateway` | `runPhpImageDeploy` 的 withEnv | 传 `HOST_GATEWAY`（留空则脚本自动探测） |
| `legacyContainers` | 同上 | 首次从旧单容器切换时，清掉占端口的旧容器名 |

> 平台由流水线已有的 `IMAGE_PLATFORM` / `prodImagePlatform` → `--platform` 传入，
> 基础镜像名由 `runtimeImage` 参数显式传入（测试服传 amd64、正式服传 arm64），无需 Docker 推断。
> `docker build` 仍需带 `DOCKER_BUILDKIT=1`（跨架构 `--platform` 依赖它）。

同时要改的两处行为：

| 位置 | 昨晚现状 | 定稿要求 |
|---|---|---|
| `materializeVegaDockerContext` | 从库里写 `vega-server/<dockerfileDir>/*` 六个文件 | 改为写 `docker/8.2/` 六个文件（与新布局一致） |
| `libraryResource('php/image-deploy.sh')` | 用库里的旧脚本 | 换成 `定稿/image-deploy.sh` |

> 这三条是**新方案与现有共享库之间唯一的硬缺口**。补完之后整套流程不需要再改模板。

---

## 8. 两台目标机的差异（冻结，别混）

| 项 | 测试服 | 正式服 |
|---|---|---|
| 地址 | `10.0.80.214` · `vega.test.moyoung.com` | `10.0.10.14`（szp-01，ARM） |
| 架构 | amd64 | aarch64 |
| Docker | 普通（deploy 在 docker 组） | **rootless**（deploy uid 1005） |
| 宿主端口 | `8180` | `19999`（旁路，不动宝塔 `:80`） |
| 反代 | 容器 `develoment`，`:81` | 无（直接宿主端口） |
| 健康检查 | 应用端口 + 反代端口都通 | 只打 `19999` |
| 迁表 | `migrate: true` | `prodMigrate: false` |
| 镜像 tag | `<sha>-b<no>` | `<sha>-b<no>-linux-arm64` |
| 产物来源 | 仓库 pull | 仓库 pull；慢时内网 `docker save \| scp \| docker load`（`SKIP_PULL=1`） |
| 单点 | 正常 | `.env` 里 `ATRIA_ENABLE=0`（IP 访问）；切域名后改回 `1` |

### 8.1 内网直传（正式服兜底路径，定稿保留）

```bash
# 构建机
docker save $REG/vega-server:<tag> | gzip -1 > /tmp/vega.tar.gz
scp /tmp/vega.tar.gz deploy@10.0.10.14:/tmp/

# 正式机
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock
docker load -i /tmp/vega.tar.gz
# 然后以 SKIP_PULL=1 跑 image-deploy.sh
```

实测：仓库 pull 431MB 超 10 分钟未完；scp 218MB 十几秒。

---

## 9. 验收标准（你方执行，我定判断口径）

| # | 项 | 通过标准 |
|---|---|---|
| 1 | 基础层 amd64 | `php -v` 出 8.2；11 个扩展全在；`nginx -v` 有输出 |
| 2 | 基础层 arm64 | `docker inspect` 的 `Architecture=arm64`；同样 11 扩展 |
| 3 | 业务层同架构 | 构建 ≤ 5 分钟；镜像内 `/var/www/html/public/index.php` 存在 |
| 4 | 业务层跨架构 | 同上，且 `Architecture=arm64`；vendor 已随上下文带入 |
| 5 | 单容器双进程 | 容器内 nginx + php-fpm 同在；FATAL 后 supervisor 应让容器退出 |
| 6 | 测试服发布 | 页面 `200`；`docker logs <项目>` 可见应用/nginx 行；Collector 能采到 |
| 7 | 正式服发布 | `:19999` 页面 `200`；容器 `Architecture=arm64`；宝塔 `:80` 未受影响 |
| 8 | 迁表 | 故意写坏的 migration → 构建失败，**旧容器仍在跑** |
| 9 | 回滚 | 改 compose 的 image 为上一版 → `compose up` → 页面 200；库表未回滚 |
| 10 | 权限 | `deploy` 无 sudo、能 docker；`/data/volumes` 为 `deploy:deploy`、非 777 |

---

## 10. 变更管理（冻结后怎么改）

**分三个层次，别搞混**：

| 想改什么 | 改哪里 | 生效方式 | 会不会被覆盖 |
|---|---|---|---|
| **单个项目的临时配置**（加挂载、调试变量） | 目标机 `/data/stacks/<p>/docker-compose.override.yaml` | `docker compose up -d` | **不会**（部署不碰它） |
| **所有项目的结构**（加公共挂载、改日志驱动） | `定稿/docker-compose.tpl.yaml` → 共享库 | 下次部署自动重写基础文件 | 会（这是设计意图） |
| **纯配置值**（数据库密码、开关） | 目标机 `/data/stacks/<p>/.env` | 重启容器 | **不会**（部署不碰它） |

具体规则：

1. **改方案** → 改本文件 + `定稿/` 下成品 → 走 PR → 合并后同步共享库。
2. **改共享库模板** → 只能走 GitHub `Ad-Quanta/jenkins-library` PR。
3. **改基础层** → 必须打新 `v<N>`，不允许原地覆盖。
4. **改部署脚本** → 先在本文件记录差异，再改 `定稿/image-deploy.sh`。

> **手改的边界（r3）**：
> - 改 **override** 或 **.env** → 完全正常，部署不会碰，不需要任何额外动作。
> - 改**基础 compose** → 会被检测到、归档到 `.archive/compose/`、diff 打到日志，然后覆盖。
>   想长期保留就抄进 override。
> - 改**共享库 mirror** → 会被每 15 分钟的回写任务推到 GitHub master。这本身就是一种存档，
>   但要留意 `pull --ff-only` 失败时 mirror 会卡住（见 `共享库改动流程.md`）。
>
> `定稿/archive-changes.sh` 作为兜底留痕：每日巡检归档 `.env`、共享库、以及"此刻实际在跑的容器"快照。

---

## 10.1 逐步作用说明

部署脚本每一阶段做什么、为什么这么做、出问题会怎样，
见 **[方案逐步讲解-r3.md**。那里按执行顺序逐步拆解了 14 个步骤。

---

## 11. 你方待办（我不执行，只列清单）

按依赖顺序：

```
① [ ] 部署 `定稿/archive-changes.sh` 到 155 并挂每日归档（配置钉钉）
② [ ] 在 amd64 上构建并推送 php-runtime:8.2-fpm-amd64
③ [ ] 在 arm64 机器上构建并推送 php-runtime:8.2-fpm-arm64（已完成）
⑤ [ ] 业务仓落 定稿/ 的六个文件到 docker/8.2/ + 根 .dockerignore
⑥ [ ] 共享库补 runtimeImage / composeTemplate / hostGateway / legacyContainers 四个参数（§7）
⑦ [ ] 共享库替换 image-deploy.sh 为 定稿/image-deploy.sh（含"覆盖前归档 compose"）
⑦b[ ] 共享库 materializeVegaDockerContext 改为「业务仓优先、不覆盖」
⑧ [ ] 两台目标机跑 定稿/host-init.sh（已初始化过的核对权限即可）
⑨ [ ] Jenkins 任务换剧本为 定稿/vega-server.Jenkinsfile，建三个参数
⑩ [ ] VERIFY_ONLY=true 先验 CI，再发测试服
⑪ [ ] 测试服首次切换（带 LEGACY_CONTAINERS + ALLOW_NO_ROLLBACK）
⑫ [ ] 验收 §9 的 5/6/8/10
⑬ [ ] TARGET=prod 走审批发正式服，验收 §9 的 7/9
⑭ [ ] 稳定后：删 docker/8.2-prod、docker/8.2-fpm 旧目录
⑮ [ ] 切域名 vega.moyoung.com，ATRIA_ENABLE 改回 1
```

---

## 12. 一页速查

```
基础层  <REG>/php-runtime:8.2-fpm-{amd64,arm64}     低频，原生架构构建，tag 带架构后缀
        业务层 FROM 时由流水线显式传 RUNTIME_IMAGE，不猜架构
业务层  <REG>/vega-server:<sha>-b<no>[-linux-arm64] 高频，FROM 基础层，只 COPY+composer
单容器  nginx+php-fpm+代码；supervisor；网关转发；80→宿主
配置    /data/stacks/<p>/{docker-compose.yaml, .env(600), current-image(600)}
数据    /data/volumes/<p>/{framework{...}, bootstrap-cache, app-uploads}
日志    stdout/stderr → Docker 50m×5 → OTel；Laravel LOG_CHANNEL=stderr
身份    容器内 root → rootless 映射宿主 deploy；目录 deploy:deploy 755，不 777
流程    校验 → 拉镜像 → migrate(新镜像) → 生成 compose → up → 健康检查
        → 成功写 current-image / 失败回滚镜像（表不回滚）
Jenkins phpCdPipeline；BRANCH=main + TARGET=(空|prod) + VERIFY_ONLY
测试    10.0.80.214:8180（反代 :81，vega.test.moyoung.com）
正式    10.0.10.14:19999（rootless、旁路、不动宝塔 :80）
迁移表  true                          正式不迁
```
