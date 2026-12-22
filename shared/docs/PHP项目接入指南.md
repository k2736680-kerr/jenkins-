# PHP 项目接入 Jenkins 指南（给新接入的同事）

> 更新：2026-12-19，按线上 Jenkins 和共享库 `master`（`35f46a2`）核对（正式发布新增必填「发布说明」与统一审计）。
> 读者：要把自己的 PHP 项目（Laravel / Hyperf）接进公司 Jenkins 的同事。
> 本文不含任何密码、token、私钥。要用的凭据都已存在 Jenkins 里，只写**凭据 ID**；缺权限找下面的「管理员」。

---

## 0. 一句话流程

你准备业务仓文件 → 填接入申请表 → 管理员建任务、建角色、准备服务器 → 你在 Jenkins 侧栏「发布」发测试服 → 测试通过后发正式服，由项目管理员点「发布正式服」。

| 谁 | 做什么 |
|---|---|
| 你（项目负责人） | 业务仓加文件（第 3 节）、填申请表（第 2 节）、发测试服、验收 |
| Jenkins 管理员（admin 角色：Mario、Frank；对接人 kerr） | 建任务、建角色给你权限、在服务器建目录和 `.env`、确认端口 |
| 项目管理员（你项目里有 `<项目>-管理员` 角色的人） | 点「发布正式服」、改正式服配置 |

**普通账号不能建任务、不能改任务脚本、不能看任务配置。** 这些都由管理员做。

---

## 1. 地址、账号、凭据

### 1.1 地址

| 东西 | 地址 |
|---|---|
| Jenkins | [http://10.0.30.155:39322/](http://10.0.30.155:39322/)（公司内网） |
| 登录方式 | 钉钉扫码登录。第一次登录后才有账号，管理员才能给你分权限 |
| 镜像仓库（国内） | `moyoung-cn-guangzhou.cr.volces.com`，命名空间 `service` |
| 镜像仓库（海外机器用） | `moyoung-ap-southeast-1.cr.volces.com` |
| 测试服 | `10.0.80.214`（x86 / amd64），部署账号 `deploy` |
| 正式服 | `10.0.10.5`（arm64），部署账号 `deploy`；另一台正式机 `10.0.10.6` |
| 测试服反向代理 | 214 上容器 `develoment`（宿主 `:81`），域名 `<项目>.test.moyoung.com` |
| 测试库 | MySQL `10.0.80.214:3306`，Redis `10.0.80.214:6379` |

### 1.2 你自己的账号要做的事

1. 钉钉登录一次 Jenkins。
2. 右上角点自己名字 → 设置 → **邮箱**：填你 git 提交用的邮箱。钉钉通知卡片按这个邮箱认人。
3. 把你的钉钉名字发给管理员，申请 `<项目>-用户` 或 `<项目>-管理员` 角色。
4. 要用 API（一般不用）：个人设置 → API Token 自己生成。用户名填 Jenkins 里显示的用户 ID（钉钉内部编号），不是中文名。

### 1.3 Jenkins 里已有的凭据（只写 ID，不用你提供）

| 凭据 ID | 用途 | 你要做的 |
|---|---|---|
| `git-mario` | 拉代码（SSH，账号 mario） | 仓库在 Codeup `moyoung/*`、GitHub `mario-moyoung/*` 下一般已能读。新仓库：请管理员确认 mario 账号有读权限，或把 `git-mario` 的公钥加成仓库的只读部署密钥（公钥找管理员要） |
| `volcengine-registry` | 推、拉火山镜像仓库 | 无。镜像仓库 `service/<项目>` 第一次推送时自动建 |
| `vega-test-ssh` | 登测试服 214（用 `deploy`） | 无 |
| `prod-deploy-ssh` | 登正式服 10.0.10.5（用 `deploy`） | 无 |
| `dingtalk-webhook` | 发布结果发钉钉群 | 无 |

**不要**把密码、AK/SK、token 写进业务仓、Jenkinsfile、compose 或提交说明。业务运行配置放服务器 `.env`（第 4 节）。

---

## 2. 接入申请表（发给管理员）

| 项 | 例子 | 说明 |
|---|---|---|
| 项目名 | `fusionhub` | = 镜像名 = 容器名 = 服务器目录名，全小写 |
| 仓库地址 | `git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/fusionhub.git` | 用 SSH 地址 |
| 类型 | Laravel（php-fpm + nginx）/ Hyperf（swoole） | 决定基础镜像 |
| 测试分支 | `test` | 测试服常用分支。发布页其实可选任何非主分支 |
| 主分支 | `master` 或 `main` | 正式服只能发它 |
| 测试服端口 | `18003` | **沿用项目原有端口**，不要自编。新端口由管理员在 214 上确认空闲 |
| 正式服端口 | `18003` | 同上 |
| 正式机 | `10.0.10.5` | 只有测试服就写「无」 |
| 容器 | `app`（单容器）或 `app` + `scheduler` | 多容器时每个都要写 |
| 健康检查地址 | `/` 或 `/api/health` | 返回 200/301/302 即可 |
| 需要的持久目录 | `storage`、`uploads` | 放 `/data/volumes/<项目>/` |
| 测试 `.env` 来源 | 214 旧站 `/home/www-data/htdocs/<项目>/.env` | 或你另发给管理员（私聊，不进群、不进文档） |
| 是否要迁表 | 否 | 默认流水线**不迁表**，表结构人工维护 |
| 项目管理员 | 张三 | 能点「发布正式服」的人 |
| 项目用户 | 李四、王五 | 能发测试服、看日志 |
| 仓库有没有 AI 审核机器人 | 无 | 装了 `adquanta-auto-ci[bot]` 才开 |

---

## 3. 业务仓要加的文件

都放业务仓，跟代码走。改配置就改仓库，每次发布会覆盖服务器上的同名文件。**主分支和测试分支都要有这些文件，内容一致。**

```text
<业务仓>/
├── Dockerfile                    打镜像
└── docker/
    ├── docker-compose.yaml       怎么跑容器
    ├── health.txt                发布后怎么判断成功
    ├── nginx.conf                Laravel 用
    ├── php.ini
    ├── fpm.conf                  Laravel 用
    └── supervisord.conf
```

### 3.1 `Dockerfile`

一份文件打 amd64 和 arm64，用 `TARGETARCH` 选基础镜像。

可用的基础镜像（都在 `moyoung-cn-guangzhou.cr.volces.com/service/`）：

| 镜像 | 用途 |
|---|---|
| `php-runtime:8.5-fpm-nginx-amd64` / `-arm64` | Laravel 等 php-fpm + nginx + supervisord |
| `php-runtime:8.5-hyperf-amd64` / `-arm64` | Hyperf + swoole |
| `php-runtime:8.5-fpm-nginx-jre17-amd64` | 同第一行，多带 Java 17（spica 在用） |

Laravel 例子：

```dockerfile
ARG TARGETARCH
FROM moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-${TARGETARCH}

# FROM 之后要用 TARGETARCH，必须再写一次
ARG TARGETARCH
ARG GIT_SHA=unknown

WORKDIR /var/www/html
# vendor 由流水线在构建前装好（composer install --no-dev），这里直接拷
COPY . /var/www/html
RUN chown -R www-data:www-data storage bootstrap/cache
```

要点：
- 镜像里**不要**跑 `composer install`。流水线在 build worker 上用 `php-ci:composer2-r1-amd64`（composer 2 + pdo_mysql）先装好 vendor。
- 流水线会传 `--build-arg GIT_SHA=<7 位提交号>`，要用就写 `ARG GIT_SHA`。
- 想用别的基础镜像，在 Dockerfile 写 `ARG PHP_IMAGE=…`，再请管理员在任务里配 `deploy.buildArgs`。

### 3.2 `docker/docker-compose.yaml`

用占位符写，测试服和正式服共用一份。流水线发布时替换：

| 占位符 | 换成 |
|---|---|
| `__NAME__` | 项目名 |
| `__IMAGE__` | 本次镜像，`<仓库>/<项目>:<sha7>-<arch>` |
| `__GIT_SHA__` | 本次 7 位提交号 |
| `__PUBLISH_PORT__` | 本环境端口 |
| `__STACK__` / `__STACK_DIR__` | `/data/stacks/<项目>` |
| `__ENV_FILE__` | `/data/stacks/<项目>/.env` |
| `__VOLUME_ROOT__` | `/data/volumes/<项目>` |
| `__HOST_GATEWAY__` | 宿主网关（连宿主上的 MySQL/Redis 用） |

单容器例子：

```yaml
name: __NAME__

x-logging: &logging
  driver: json-file
  options:
    max-size: "100m"
    max-file: "3"

services:
  app:
    image: __IMAGE__
    container_name: __NAME__
    restart: unless-stopped
    env_file:
      - __ENV_FILE__
    environment:
      SERVICE_VERSION: "__GIT_SHA__"
      LOG_CHANNEL: stack
      TZ: Asia/Shanghai
    ports:
      - "__PUBLISH_PORT__:80"
    volumes:
      - __VOLUME_ROOT__/storage:/var/www/html/storage
      # 四份配置的挂载：照抄 fusionhub 业务仓 docker/docker-compose.yaml 的 volumes 段
      # 形如 __STACK__/nginx.conf:<容器内路径>:ro
    extra_hosts:
      - "host.docker.internal:__HOST_GATEWAY__"
    logging: *logging
```

多容器（例：加一个定时任务）：容器名写 `__NAME__-app`、`__NAME__-scheduler`，**每个跑本项目镜像的服务都要写** `SERVICE_VERSION: "__GIT_SHA__"`。

容器内代码目录、配置挂载路径以基础镜像为准，直接抄样板项目最稳。参考现成项目：fusionhub、deneb（单容器），pollux、proxima（app + scheduler），sirius-grpc、alphecca-grpc（Hyperf）。

不要写：
- `image: xxx:latest`（发布前自检会直接失败）；
- 写死的密码；
- `build:` 段（服务器不打包）。

### 3.3 `docker/health.txt`

每个容器一行。发布后按它检查，不通过就自动回滚到上一版镜像。**缺这个文件就不检查、也不回滚。**

```text
# 容器名|http|端口|路径|可接受状态码|Host头(可空)
fusionhub|http|__PUBLISH_PORT__|/|200,301,302|
# 后台容器只看是否在跑
fusionhub-scheduler|running
```

容器名必须和 compose 里的 `container_name` 渲染后一致。

### 3.4 配置文件

`nginx.conf`、`php.ini`、`fpm.conf`、`supervisord.conf` 放 `docker/`。发布时 `docker/` 下除 compose、override、README、health.txt 以外的文件都会同步到服务器 `/data/stacks/<项目>/`。

### 3.5 自查

```bash
git diff origin/master origin/test -- Dockerfile docker/   # 应为空
docker compose -f docker/docker-compose.yaml config >/dev/null  # 占位符会报警告，语法不报错就行
```

---

## 4. 服务器准备（管理员做，你确认）

测试服 214 和正式服都要：

| 路径 | 内容 | 要求 |
|---|---|---|
| `/data/stacks/<项目>/.env` | 业务运行配置（DB、Redis、APP_KEY 等） | 属主 `deploy`，权限 `600`。**没有就发布失败** |
| `/data/stacks/<项目>/docker-compose.override.yaml` | 单台机器的特殊设置 | 流水线第一次自动建，之后不碰。**里面不能写 `image`** |
| `/data/volumes/<项目>/` | 持久数据，如 `storage/{app,framework,logs}` | 属主 `deploy` |
| 端口 | 申请表里的端口 | 214 上 `ss -ltn` 确认空闲 |

其余文件（compose、conf、`current-image`）由流水线写，不要手改。

测试服配置以后可以自己改：任务侧栏「配置文件」→ 测试服 → 改 → 保存并重启（见第 7 节）。

---

## 5. 任务脚本（管理员建任务时用）

任务放 `biz-products/<项目>`。脚本只写参数，流程在共享库里。下面是 fusionhub 线上脚本去掉项目特例后的样板：

```groovy
@Library('jenkins-library@master') _

properties([parameters(phpParams(testBranch: 'test', prodBranch: 'master'))])

phpCdPipeline(
    projectName       : '<项目>',
    repo              : '<仓库 SSH 地址>',
    credentialsId     : 'git-mario',
    testBranch        : 'test',
    prodBranch        : 'master',
    enableProd        : true,          // 只有测试服就写 false，并删掉 prod 段
    notify            : true,

    // CI：composer install → audit → php -l → phpunit
    composerIgnorePlatformReqs: 'php',  // 按需加 ext-gd,ext-imagick 等
    composerAudit     : 'warn',
    env               : [               // 单元测试用，不是线上配置
        APP_ENV         : 'testing',
        DB_CONNECTION   : 'sqlite',
        DB_DATABASE     : ':memory:',
        CACHE_DRIVER    : 'array',
        SESSION_DRIVER  : 'array',
        QUEUE_CONNECTION: 'sync',
    ],
    timeoutMinutes    : 45,

    imageRepo         : 'moyoung-cn-guangzhou.cr.volces.com/service/<项目>',
    registryCredential: 'volcengine-registry',

    deploy            : [
        composeFile  : 'docker/docker-compose.yaml',
        configDir    : 'docker',
        healthFile   : 'docker/health.txt',
        healthWaitSec: '180',
        keepImages   : '3',
        // buildArgs : [PHP_IMAGE: '…'],   // 只在 Dockerfile 有 ARG PHP_IMAGE 时写
    ],

    test              : [
        target       : 'test-214',
        host         : '10.0.80.214',
        sshCredential: 'vega-test-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/amd64',
        publishPort  : '<测试端口>',
        hostGateway  : '10.0.80.214',
    ],
    prod              : [
        target       : 'prod-5',
        host         : '10.0.10.5',
        sshCredential: 'prod-deploy-ssh',
        sshUser      : 'deploy',
        platform     : 'linux/arm64',
        publishPort  : '<正式端口>',
        hostGateway  : 'host-gateway',
    ],
)
```

Hyperf 项目另加两项（照 sirius-grpc）：`image: 'moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-hyperf-amd64'`（CI 要 swoole），`testCmd: 'composer install … && composer test'`。

不要写 `migrate`：流水线默认不迁表。要迁表请先和管理员说。

管理员同时建两个角色（`权限分配说明.md`）：`<项目>-用户`（Read、Build、Cancel、TestRelease）、`<项目>-管理员`（再加 ProdRelease），范围 `^biz-products(/<项目>)?$`。

---

## 6. 发布

### 6.1 测试服

1. 打开任务 → 侧栏「**发布**」。
2. 环境选「测试服」，分支选你的分支（主分支以外都可以）。
3. 点「发布」。

**推代码不会自动发布**，每次都要点。

流程：拉代码 → composer / 语法 / 单元测试 → 在 build worker 打镜像推仓库 → 登测试服 → 换 compose → 起容器 → 按 health.txt 检查 → 失败自动回滚。

成功的日志里能看到 `compose verified`、`health ok`、`DEPLOY_OK image=…:<sha7>-amd64`。

### 6.2 正式服

1. 侧栏「发布」→ 环境选「正式服」。分支自动锁成主分支。
2. 必填「**发布说明**」（功能变更、修复内容、影响范围及必要风险，不得为空或纯空白），点「发布」。
3. 流水线先发测试服，同时打好正式（arm64）镜像。
4. 停在「**审批正式**」，弹窗展示项目、目标环境、发布版本、申请人、申请时间及发布说明，等全局 `admin` 或项目管理员审批。点了才发正式服，只拉现成镜像，不重新打包；拒绝或取消不会发布。
5. 正式失败不用从头跑：打开那次构建 → **Restart from Stage** → 选「审批正式」→ 再点发布（直接选「部署正式服」会被拦截）。
6. 每次正式发布申请、审批及结果都会记录到控制器 `prod-release-audit.jsonl` 并归档 `prod-release-audit.json`（插件升级后可在「发布」页底部直接查看最近 20 条）。

正式服会中断几秒，挑访问少的时候发，一次发完，不要反复发。

---

## 7. 日常运维（侧栏）

| 侧栏 | 能做什么 | 谁能用 |
|---|---|---|
| 发布 | 发测试服 / 正式服 | 项目用户；「发布正式服」只有项目管理员 |
| 运维 | 查看日志（200/500/1000 行）、健康检查、重启 | 项目用户；正式服重启只有项目管理员 |
| 配置文件 | 看、改、下载 `.env`，保存后自动重启 | 测试服：项目用户；正式服：项目管理员 |

改配置会先在服务器 `.archive/config/` 备份（留 30 份），操作记录在页面底部。

---

## 8. 规矩

| 规矩 | 说明 |
|---|---|
| 只在 build worker 打包 | 155、测试服、正式服都不 `docker build`、不 `git pull` |
| 镜像名 | `<项目>:<git-sha7>-<arch>`，arch 只写 `amd64` / `arm64` |
| 正式要人点 | 全局 `admin` 或项目管理员审批；申请时必填「发布说明」并留存审计记录 |
| 不迁表 | 表结构人工维护 |
| 不配代理 | 内网直连外网 |
| 不在业务仓放密码 | 配置放服务器 `.env` |
| 提交邮箱 | 和 Jenkins 个人资料里的邮箱一致 |
| 任务描述 | 是公共面板，不写调试信息 |

---

## 9. 常见报错

| 日志里看到 | 原因 | 怎么办 |
|---|---|---|
| `Permission denied (publickey)` / `Repository not found` | `git-mario` 读不到仓库 | 找管理员给 mario 账号或部署密钥读权限 |
| `缺少必须的文件 …/.env` 或 `权限是 …，必须是 600` | 服务器上没有 `.env` 或权限不对 | 找管理员建 `/data/stacks/<项目>/.env` |
| `合并 override 后镜像不是本次的…` | override 里写了 `image` | 删掉 override 里的 `image` |
| `健康检查的容器 … 在 compose 里没有` | health.txt 容器名和 `container_name` 不一致 | 改成一致 |
| `container … not running` / 健康检查超时 | 容器起不来或健康地址不对 | 侧栏「运维」看日志；核对 health.txt 的容器名、端口、路径 |
| `PDO::MYSQL_ATTR_SSL_CA` / `package:discover` 失败 | CI 镜像缺 pdo_mysql | 共享库默认已用 `php-ci:composer2-r1-amd64`，任务里别覆盖 `image` |
| `${TARGETARCH}` 为空 | `FROM` 后没再写 `ARG TARGETARCH` | 补上 |
| `blob sha256:… not found` | 推送偶发问题 | 共享库会自动补传重试；仍失败找管理员 |
| 同一提交要重打镜像 | 镜像已存在会跳过 | 管理员用带参数构建勾 `FORCE_BUILD` |
| `DEPLOY_FAILED: 节点 … 无法 SSH` | 网络或密钥 | 找管理员 |
| 日志里 `SERVICE_VERSION` 是 `unknown` | compose 没写 `SERVICE_VERSION: "__GIT_SHA__"` | 补上（只告警，不拦发布） |

---

## 10. 参考

| 想看 | 文件（本仓库） |
|---|---|
| 单容器样板 | `projects/fusionhub/`、`projects/deneb/` |
| 多容器样板 | `projects/pollux/`、`projects/proxima/` |
| Hyperf 样板 | `projects/sirius-grpc/`、`projects/alphecca-grpc/` |
| 通用规则 | `shared/docs/所有项目通用规则.md` |
| 管理员步骤 | `shared/docs/新项目接入清单.md` |
| 权限 | `shared/docs/权限分配说明.md` |
| 侧栏功能 | `shared/docs/固定动作说明.md` |
| 共享库代码 | `shared/jenkins-library/vars/phpCdPipeline.groovy`、`resources/deploy.sh` |
