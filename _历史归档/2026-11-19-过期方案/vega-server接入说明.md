# vega-server 接入说明（phpCdPipeline = CI/CD）

## 这条流水线做什么

| 阶段 | 做什么 |
|---|---|
| **CI（验证）** | 与公共 `phpPipeline` 相同（`phpSettings`）：install → **audit** → **php -l** → **phpunit(Unit)** → 有工具再跑静态分析 |
| **CD（测试服）** | CI 通过后，SSH 到 `10.0.80.214`，git 更新 htdocs，容器内 composer + reload php-fpm（现成 Docker 运行时） |
| **正式服** | 默认关（`enableProd: false`）；以后走火山镜像 |

**不用 AI 审核。** 开发把代码推到测试分支 `dev`，在 155 这台 Jenkins 上构建即可。

## 形态

| 项 | 值 |
|---|---|
| 任务 | `moyoung-service/vega/vega-server` |
| 模板 | **`phpCdPipeline`**（共享库短参数） |
| 只要 CI、不部署 | 用 `phpPipeline`，或构建参数 `VERIFY_ONLY=true` |
| 仓库 | `git@github.com:mario-moyoung/vega-server.git` |
| 测试分支 | **`dev`** → CI 通过后自动部署测试服 |
| 凭据 | `git-mario`（SSH） |
| 测试机 | `vega-test-ssh` → `kerr@10.0.80.214` |
| 落点 | `/home/www-data/htdocs/vega-server`，容器 `develoment`（:81） |
| 回滚 | `~/cd-baselines/vega-server/current-sha.txt` |

任务剧本：本仓库 `vega-server.Jenkinsfile`（只改参数）。

## 共享库里有什么 PHP 模板

| 模板 | 用途 |
|---|---|
| `phpPipeline` | **只做 CI**（默认 `composer install` + phpunit） |
| `phpCdPipeline` | **CI + 测试服 CD**（本任务） |
| `examples/php.Jenkinsfile` / `phpCd.Jenkinsfile` | 调用示例 |

库里**没有**单独的 Sonar/Snyk/Trivy 任务模板。PHP 侧漏洞门禁用 Composer 自带的 **`composer audit`**（读 GitHub Advisory / Packagist 安全数据库）。静态分析（phpstan/psalm）要项目 `require-dev` 里先有工具再加进 `testCmd`；当前 vega-server 只有 phpunit，所以 CI 用 **audit + lint + Unit**。

## 和「拉业务镜像部署」的关系

- **测试服**：不打业务镜像；CI 用的 `composer:2` 只是**验证容器**。
- **正式服**：以后才 build/push 火山镜像（对齐 martech）。

## Worker 拉 `composer:2` 失败说明

agent 进程有 `HTTP_PROXY→155:17887`，但 **`docker pull` 走 Docker daemon**，daemon 没配代理时直连 Hub 会超时/DNS 异常。  
共享库 `dockerTest` 已加：**Hub 拉失败则改走 `docker.m.daocloud.io` 再 tag**。长期仍建议给各 worker daemon 配上同一代理。

## 验收

1. http://10.0.30.155:39322/job/moyoung-service/job/vega/job/vega-server/
2. Build with Parameters，`BRANCH=dev`（或推 `dev` 后点构建）
3. 看「验证」是否跑过 audit / lint / phpunit；通过后看测试服
