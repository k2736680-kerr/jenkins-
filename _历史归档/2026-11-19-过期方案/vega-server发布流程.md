# vega-server 发布流程（标准）

> 最后更新：2026-11-18
> 这份文档记录经过实际验证、可以照做的流程。所有结论都有现场证据，不是推测。

---

## 0. 一页速查

| 环境 | 地址 | 分支/参数 | 构建架构 |
|---|---|---|---|
| 测试服 | `vega.test.moyoung.com`（`10.0.80.214:8180`） | `BRANCH=main, TARGET=test` | amd64（原生） |
| 正式服 | `http://10.0.10.14:19999`（旁路） | `BRANCH=main, TARGET=prod` | **arm64（跨架构）** |

发布命令（Jenkins）：

```text
BRANCH=main  TARGET=test   → 只发测试服
BRANCH=main  TARGET=prod   → 先测发 214 → 人工审批 → 发正式服 10.0.10.14
```

---

## 1. 环境事实（已验证）

| 项 | 值 |
|---|---|
| Jenkins | `http://10.0.30.155:39322/`，任务 `moyoung-service/vega/vega-server` |
| 构建节点 | worker-01~05，全部 **x86_64** |
| 测试机 | `10.0.80.214`（amd64），账号 `deploy`，凭据 `vega-test-ssh` |
| 正式机 | `10.0.10.14`（**aarch64**），账号 `deploy`，凭据 `prod-deploy-ssh` |
| 镜像仓库 | `moyoung-ap-southeast-1.cr.volces.com/service/vega-server` |
| 代码仓 | `git@github.com:mario-moyoung/vega-server.git`，凭据 `git-mario` |
| 分支 | 只有 `main`、`test`。**没有 release 分支** |

### 正式机特殊事项

正式机 `deploy` **没有 sudo**，只有 docker 组。以下操作必须 root：

- 修改 `/etc/docker/daemon.json`
- 重装系统包（`runc`、`libseccomp2`）
- 改 `/data` 下属主

---

## 2. 构建策略：为什么两种架构走不同路径

### 2.1 问题

正式机是 ARM，构建机是 x86。跨架构构建时：

- 需要 qemu 模拟 arm64（已在 4 台 worker + 155 上装好）
- **qemu 下 composer 极慢**：一个包 `git clone` 要 5 分钟
- `codeload.github.com`（zip 下载）在构建网络**不通**，只有 git 协议通

### 2.2 解决：宿主机预装 vendor

```
x86 宿主机（原生，快）
  └─ composer install --prefer-dist  →  vendor/ 目录
       └─ 随 Docker 上下文 COPY 进 arm64 镜像
            └─ Dockerfile 检测到 vendor/autoload.php → 跳过 composer install
```

对应实现：

- Dockerfile 的 `ARG PREBUILT_VENDOR=1`
- 流水线在 `IMAGE_PLATFORM` 与宿主机架构不一致时，自动先跑预装

实测效果：arm64 镜像构建从「卡死 20 分钟以上」降到「几分钟完成」。

### 2.3 关键约束

| 规则 | 原因 |
|---|---|
| 预装必须用 `--prefer-dist`，不能用 `--prefer-source` | source 要逐包 git clone，在代理下超时 |
| `docker build` 必须传代理 | 构建机不直连外网 |
| 同架构构建不做预装 | 原生 composer 本来就快，多此一举 |

---

## 3. 网络与代理

```text
构建机/worker  ──代理──►  155:17887  ──►  外网
```

实际验证结果：

| 路径 | 结果 |
|---|---|
| worker 直连 GitHub | ❌ 不通 |
| worker 经 155:17887 访问 GitHub **git 协议** | ✅ 通 |
| worker 经 155:17887 访问 **codeload（zip）** | ❌ 不通 |
| 阿里云 composer 镜像 | ✅ 通 |
| 阿里云 apt 源 | ✅ 通 |

**所以：一切依赖下载走 git 协议 + 国内镜像，不要依赖 GitHub zip。**

Dockerfile 里已配置：

- apt → `mirrors.aliyun.com`（含 arm64 的 `ports.ubuntu.com` → `ubuntu-ports`）
- composer → `mirrors.aliyun.com/composer`
- 基础镜像 → `docker.m.daocloud.io`

---

## 4. 镜像 tag 规则

```text
<sha>-b<构建号>[-<平台>]

例：
  b3c3ab6-b44                 测试服 amd64
  b3c3ab6-b44-linux-arm64     正式服 arm64
```

**为什么带构建号**：之前只用提交号，同一个 tag 在不同构建里内容不同，导致测试机上的旧镜像顶替新构建，或被迫每次重拉 635MB。

带构建号后：

- 每版 tag 唯一
- 部署脚本「本地有就直接复用」，不重复下载
- 回滚精确到构建

---

## 5. 部署方式

### 5.1 标准方式（走仓库）

```text
构建机 build → push 仓库 → 目标机 pull → compose up
```

适用：网络正常时。

### 5.2 内网直传（推荐，快）

```text
构建机 docker save | gzip → scp 到目标机 → docker load → compose up
```

适用：目标机拉仓库慢（**正式机实测很慢**）。

实测对比：

| 方式 | 耗时 |
|---|---|
| 正式机从仓库 pull 431MB | 10 分钟未完成，超时 |
| 内网 scp 218MB 压缩包 | 十几秒 |

**结论：正式服优先用内网直传，仓库只作备份。**

### 5.3 部署脚本职责

`resources/php/image-deploy.sh` 负责：

1. 若 tag 已存在 → 直接复用，否则 pull
2. `MIGRATE=1` 时，用**新镜像**跑一次性容器迁表，失败则不切容器
3. `compose up`
4. 健康检查：应用端口 **和** 反代端口都要通
5. 失败只回滚镜像，**不回滚库表**

---

## 6. 数据库

| 项 | 做法 |
|---|---|
| 库位置 | 库不跟应用容器走。测试库 `10.0.80.214:3306/vega`，正式库 `10.0.10.15:41721/vega` |
| 连接信息 | `/data/stacks/vega-server/.env`，`deploy:deploy`、`600` |
| 迁表 | 测试服 `migrate: true`；**正式服 `prodMigrate: false`**（旁路阶段不动现网库） |
| 回滚 | 只换镜像，库表不自动撤销 |

`.env` 不进镜像、不进 git。容器入口脚本以 root 读挂载文件，复制给 `www-data`（640），不把密钥文件直接暴露给 www-data。

---

## 7. 已知坑（都踩过，按此避免）

### 7.1 正式机 Docker 起不了任何容器

**现象**：

```
runc: error while loading shared libraries: libseccomp.so.2: Permission denied
docker run 任何镜像 → exit status 127
```

**根因**：`/etc/docker/daemon.json` 里的 `"no-new-privileges": true`。

**修复**（root）：

```bash
cp /etc/docker/daemon.json /etc/docker/daemon.json.bak
sed -i '/"no-new-privileges"/d' /etc/docker/daemon.json
python3 -c "import json;json.load(open('/etc/docker/daemon.json'));print('JSON_OK')"
systemctl restart docker
docker run --rm alpine:3.19 echo DOCKER_OK
```

### 7.2 缺少 gRPC 扩展 → 表盘市场页面 500

**现象**：`RuntimeException In BaseGRPC.php line 83: 缺少 gRPC 扩展`

**根因**：镜像里没有 `php8.2-grpc`。

**已修复**：Dockerfile 的 apt 安装列表加入 `php8.2-grpc`，并加构建期断言（没有就构建失败）。

### 7.3 正式服登录被 OAuth 拦截

正式 `.env` 里 `ATRIA_ENABLE=1`，访问会 302 跳到 `atria.moyoung.com` 单点登录。

旁路验证阶段（IP 访问）要关掉：

```bash
sed -i 's/^ATRIA_ENABLE=.*/ATRIA_ENABLE=0/' /data/stacks/vega-server/.env
cd /data/stacks/vega-server && docker compose up -d --force-recreate
```

**切正式域名 `vega.moyoung.com` 后必须改回 `1`。**

### 7.4 composer 平台检查误报

`composer.lock` 里 `symfony/css-selector` 声明 `php >= 8.4.1`，但运行时是 8.2。

- 业务仓的解法：在 `composer.json` 里把该包钉到 `^7.0`
- 过渡期：composer 加 `--ignore-platform-req=php`

### 7.5 `printf %q` 在 dash 下不支持

部署脚本曾用 `printf "X=%q"` 传参，Jenkins 的 `sh` 是 dash，直接报错。已改为引号包裹。

---

## 8. 日常操作

### 发测试服

```text
Jenkins → vega-server → Build with Parameters
  BRANCH=main
  TARGET=test
```

### 发正式服

```text
Jenkins → vega-server → Build with Parameters
  BRANCH=main
  TARGET=prod
→ 先自动发 214 → 等待人工点「发布正式服」→ 发 10.0.10.14
```

### 手工发正式服（走内网直传，最快）

```bash
# 1. 155 上构建 arm64 并打包
cd ~/vega-build
docker build --platform linux/arm64 --build-arg PREBUILT_VENDOR=1 \
  -f docker/8.2-prod/Dockerfile -t $REG:$TAG .
docker save $REG:$TAG | gzip -1 > /tmp/vega.tar.gz

# 2. 传到正式机
scp /tmp/vega.tar.gz deploy@10.0.10.14:/tmp/

# 3. 正式机上加载并起容器
docker load -i /tmp/vega.tar.gz
cd /data/stacks/vega-server && docker compose up -d --force-recreate
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:19999/admin/auth/login
```

### 回滚

```bash
cd /data/stacks/vega-server
# 改 docker-compose.yaml 里的 image 为上一版 tag
docker compose up -d --force-recreate
```

库表不自动回滚。

---

## 9. 待办

- [ ] 切正式域名 `vega.moyoung.com`，`ATRIA_ENABLE` 改回 `1`
- [ ] 决定正式库何时迁表（当前 `prodMigrate: false`）
- [ ] 业务仓 `composer.json` 钉住 `symfony/css-selector:^7.0`，去掉 `--ignore-platform-req=php`
- [ ] CI 的 `composer audit` 目前是 warn 不阻断（锁文件有 39 条公告，含 1 条严重）
- [ ] 把内网直传做成流水线可选项（目前手工）
