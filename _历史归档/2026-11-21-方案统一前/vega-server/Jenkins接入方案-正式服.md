# Jenkins 接入方案 · vega-server 正式服

> 这是现行要求。后面改流水线或接同类项目，先看这里的「为什么」，不要按旧文档改回去。
> 构建失败时间线和 14 上 runc 的主机问题见 [Jenkins流水线现状与推进方案.md](Jenkins流水线现状与推进方案.md)。
> 镜像形态的真源在 `定稿/`。

---

## 1. 要做成什么样

一个应用一个容器：nginx + php-fpm + 代码，对外 80，宿主端口 `19999`。
统一网关做 HTTP 转发，不要再为每个 PHP 服务单独起 nginx 容器。

进程由 `定稿/start-container` 用 `wait -n` 管。

- 不用 systemd：rootless Docker 拿不到 cgroup，`RLIMIT_CORE` 起不来。
- 不用 supervisor：两个进程不值得再装包、再加配置和 watchdog。库里如果还留着 `supervisord.conf` / `fatal-watchdog`，以 `定稿/` 为准删掉。

日志：`LOG_CHANNEL=stderr`，nginx / php-fpm 进 stdout/stderr，Docker json-file 再交给 OTel。不要把业务日志再 bind 到 `/data/logs`。

基础镜像：`moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-arm64`。
应用镜像：`moyoung-cn-guangzhou.cr.volces.com/service/vega-server:<sha>-b<构建号>-linux-arm64`。
正式机：`deploy@10.0.10.14`，rootless，旁路端口，不动宝塔 `:80`。
迁表：`prodMigrate: false`，旁路阶段不动现网库。

---

## 2. 流水线怎么跑

任务 `moyoung-service/vega/vega-server`，脚本就是 `定稿/vega-server-prod.Jenkinsfile`，调用共享库 `phpCdPipeline`。

`testBranch` 和 `prodBranch` 都是 `main`。不传 `TARGET=prod` 会走测试轨；当前又 `skipTestDeploy: true`，结果是构建完就停。发正式必须 `TARGET=prod`。`VERIFY_ONLY` 只用于不部署的验证，正常发布保持 false。

正常顺序：

1. CI：在 x86 的 build 节点上打 arm64 运行镜像，再在镜像里跑验证。
2. 跳过测试服（`skipTestDeploy: true`）。
3. 审批正式。有「正式环境发布」权限的 Jenkins 账号点一次。
4. 打正式镜像、推广州仓、SSH 到 14、`compose up`、健康检查 `/admin/auth/login`。

Mac `10.0.33.68` 没有 DNS，不能拿来当 arm64 构建机。正式镜像就在现有 x86 worker 上交叉编译。

---

## 3. 这些要求是踩坑定下来的

每一条都对应一次真实失败。改共享库时不要拆掉。

| 要求 | 为什么 |
|---|---|
| 拉 `php-runtime` 之前先 `docker login` 广州仓 | CI 和正式构建都要。登录放在 `docker build` 后面，私有基础镜像会 `pull access denied`（#48、#51） |
| 交叉编译时在宿主机预装 `vendor`，传 `PREBUILT_VENDOR=1` | x86 上用 qemu 跑 `composer`，GitHub 的 `dcat-admin` 会在 300 秒超时（#52，curl 28） |
| `.dockerignore` 末尾必须 `!vendor` | 业务仓通常排除 vendor。预装的依赖进不了镜像，`artisan` 找不到 `autoload.php`（#53） |
| `package:discover` 前删掉 `bootstrap/cache/*.php` | `--no-dev` 不含 Ignition，仓库里的 `packages.php` 还登记着它（#49） |
| `composer install` 用 `--no-scripts` | 这一步镜像里还没有 `artisan`，Laravel 的 post-autoload-dump 会失败 |
| Dockerfile、`start-container` 以共享库定稿覆盖业务仓旧文件 | 业务仓那份是旧的。按「仓里有就不覆盖」会把修复盖掉（#49 的 Ignition，#59 的入口） |
| 入口写成 `ENTRYPOINT ["/bin/bash", "/usr/local/bin/start-container"]` | 不依赖脚本 shebang。shebang 或换行不对时，runc 会报 127 |
| `skipTestDeploy` 时，正式阶段也必须自己构建并推送 | 同架构时流水线默认复用测试服镜像。测试服被跳过，那个镜像根本不存在（#56） |
| 部署脚本里可选变量用 `${VAR:-}` | `PROXY_PORT`、`HEALTH_HOST` 为空时，`set -u` 会直接退出（#54、#56） |
| 远端用 `bash /tmp/php-image-deploy.sh` | 14 的 `/tmp` 是 noexec，直接执行脚本是 Permission denied，退出码 126（#57） |
| compose 不要写 `user: "0:0"` | rootless 下这行会让 runc 127。容器内 root 由 Dockerfile 的 `USER 0:0` 保证 |
| `prod-deploy-ssh` 的范围必须是 GLOBAL | `SYSTEM` 范围任务看不见，报 `Could not find credentials entry`（#55） |
| `extra_hosts` 写真实 IP `10.0.10.14` | rootless 下 `host-gateway` 不可靠 |
| compose 必须挂 `__VOLUME_ROOT__/uploads` → `public/uploads` | 图片不在 `storage/app/public`。漏了这行页面能开、历史图片全 404 |
| 14 的 rootless Docker PATH 里 `/usr/bin` 要在 `/usr/sbin` 前面 | `/usr/sbin/runc` 被 AppArmor 拦住，加载 `libseccomp.so.2` 失败，退出码 127。`/usr/bin/runc` 是同一份二进制，可以跑。见现状文档 §4、§6 |

---

## 4. 同类项目怎么接

复制 `定稿/vega-server-prod.Jenkinsfile`，只改项目参数。流水线阶段、登录顺序、预装 vendor、部署脚本不要另写一套。

| 改这些 | 改成 |
|---|---|
| `projectName` / `repo` / `credentialsId` | 本项目 |
| `imageRepo` | `.../service/<项目名>` |
| `prodHost` / `prodSshCredential` / `prodSshUser` | 正式机。SSH 凭据必须是 GLOBAL 的私钥 |
| `prodPublishPort` / `prodHealthPath` | 本服务端口和健康检查 |
| `prodEnvFile` | `/data/stacks/<项目>/.env`，含 `LOG_CHANNEL=stderr`，权限 600 |
| `legacyContainers` | 要清掉的旧容器名，没有就留空 |
| `runtimeImage` | 只有 PHP 版本不同才换 tag |

正式机事先放好 `/data/stacks/<项目>/.env`。`prodMigrate` 在确认可以迁表之前保持 false。

业务仓最少交 `docker/8.5-fpm/Dockerfile`。`start-container`、nginx、php-fpm 配置由共享库在构建前写入；入口脚本和 Dockerfile 以库里的定稿为准，业务仓的旧副本不保留。
