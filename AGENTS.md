# Jenkins 自动化文档仓 · Agent 持久记忆

> 仓库：GitHub `k2736680-kerr/jenkins-`，同步仓 `Ad-Quanta/jenkins-docs`。本机 `~/AutoTestTools/Projects/jenkins-`。
> 本仓是**文档 + 线上脚本快照**，不在这里直接改线上。线上真相在 Jenkins 和 155 上。

## 接手先读

1. `shared/docs/所有项目通用规则.md`
2. `shared/docs/新项目接入清单.md`
3. `shared/docs/访问凭据与登录方式.md`（不含明文）
4. 要动的项目：`projects/<项目>/接入方案.md`；目标机见 `shared/docs/目标机清单.md`
5. **接入新项目或出接入提示词**：先读 `shared/docs/新项目接入提示词模板.md`，按它的五步做（只读核对 → 写项目事实表 → 按规则定参数 → 对共享库代码自检 → 拼提示词）。不凭记忆、不照别的项目猜。项目特例只写进 `projects/<项目>/接入方案.md`，不改模板。

## 线上在哪

| 东西 | 位置 |
|---|---|
| Jenkins | [http://10.0.30.155:39322/](http://10.0.30.155:39322/)，文件夹 `ad-products`、`ai-products`、`app-products`、`biz-products`（下有子文件夹 `sirius`、`spica`、`vega`）、`middleware` |
| 共享库 | 155 容器内 `/var/jenkins_home/jenkins-library-mirror`，分支 `master`（当前 `32e1f35`；回退标签 `pre-platform-unify-20261222T053634Z`）。Jenkins 读这份 mirror。GitHub `Ad-Quanta/jenkins-library` 的 `master` 由 155 每 15 分钟从 mirror 备份，以 mirror 为准。`vars/goCdPipeline.groovy` 仍是 `cdCore` 薄入口；`martechmng-be` 的审核结果用 `JsonSlurperClassic` 解析。`clean` 继续发布；只有 P2 也继续；有 P0 或 P1 时弹出 `Approve release`，确认后继续。本仓 `shared/jenkins-library/` 是快照，`_SNAPSHOT.txt` 写了提交号。**更新共享库**：改 `jenkins-library` 仓 → 跑 `test/run.sh` → 推 GitHub → 再推 mirror：mirror 的 master 是检出状态，不能直接推，先推到旁支再在 mirror 里 `git merge --ff-only`；推前若报 `unable to create temporary object directory`，是 `.git` 属主被容器改成 uid 1000，先 `sudo chown -R hadoop:hadoop .git`，合并后改回 `1000:1000` |
| 启动脚本 | 155 `/data/stacks/jenkins/deploy/init.groovy.d/`；本仓 `shared/jenkins-init/` 是副本（`security.groovy` 含密码，不进本仓） |
| Windows 打包 Jenkins | `10.0.10.204:8082`、`10.0.10.205:8082`（固件打包，独立实例）；钉钉登录 + 本地账号，脚本见 `shared/jenkins-init/win-*.groovy`，说明见 `shared/docs/访问凭据与登录方式.md` 2.5 |
| 插件 martech-ops-report | 源码维护在 `Ad-Quanta/jenkins-platform`（本仓 `shared/jenkins-ops-report/` 为快照），由 `jenkins-platform` 流水线编译并更新到 155 `plugins/martech-ops-report.jpi` |

任务清单（以 Jenkins 线上为准）：`ad-products/` 下 activity-core、activity-web、adoptrack-auth、alnair、martechmng-be、martechmng-fe、membership-core（`altair` 当前为空文件夹）；`ai-products/python-insight`；`app-products/` 下 flutter-ci、auro-talk/{android,ios}、stepfit/{android,ios}（Flutter，走 `flutterAndroidPipeline` / `flutterIosPipeline`，参数、状态、审批、审计与其他栈一致，规则 26）、mediation-sdk/{android,ios}（任务内脚本，参数、状态、审批与其他任务一致；业务仓 `test` 分支已换成同一套脚本）；`biz-products/` 下 alphecca-grpc、crp-server、deneb、fusionhub、moy-requestly、phact、pollux、proxima、weather-api、`sirius/` 下 sirius-grpc、sirius-proxy、`spica/` 下 spica、spica-go、`vega/` 下 vega-api、vega-server；`middleware/` 下 bytebase、dagster、jenkins-platform、jumpserver、magpie、new-api、seaweedfs、wedata-ci、wedata-insight。

按模板分类：Go / PHP / Python / Next 业务服务 = `<栈>CdPipeline`（`cdCore` 薄入口）；前端 activity-web、martechmng-fe = `frontendCdPipeline`；bytebase、jumpserver、magpie、new-api、wedata-insight = `composeStackPipeline`；jenkins-platform、seaweedfs、wedata-ci、dagster、mediation-sdk 是各自的脚本，但参数页、`DRY_RUN`、发布审批、`cdStatus` 与当前方案一致。wedata-ci 仍在 155 构建；审核修复已在远端 `main`，发布时仍写回部署目录。所有任务共用 `jenkins-library@master`。

**目录显示名**：只改显示名不改 name / URL（广告服务、AI 服务、移动应用、业务服务、基础设施；Auro Talk、StepFit、Mediation SDK、Sirius、Spica、Vega；任务 Android / iOS），所有任务保留 20 次构建，见通用规则 28。

**改文件夹名或移动任务后**，要同步：角色范围（Role Strategy）、`martech-github-hook.groovy` 里的任务路径、文档。

## 目录

```text
projects/<项目>/   接入方案.md（唯一手册）+ Jenkinsfile（线上任务脚本快照）
projects/k3s-migration/   ADQ-656 评估与 PoC（独立课题）
shared/docs/       通用规则、接入清单、目标机清单、凭据方法、权限、固定动作、节点、目录标准、Next 基础镜像
shared/node-base/  Next 的 node-build / node-runtime / deps 样板（还没推进火山仓）
shared/jenkins-library/   共享库快照（_SNAPSHOT.txt 写了提交号）
shared/jenkins-init/      155 启动脚本副本、worker 基线检查
shared/jenkins-ops-report/  插件源码（运维、配置文件页面）
shared/jenkins-dingtalk-oidc/  钉钉登录服务源码副本（线上源码 155 /home/hadoop/Projects/adoptrack-auth-src）
secrets/           git 忽略：jenkins.env、servers.env 等
```

## 方案铁律

- 发布：侧栏「发布」→ 选测试环境/生产环境 → 选分支 →（**生产环境必填**「发布说明」，非空非纯空白）→ 点发布。**推代码不自动部署**。
- **只有生产环境的服务不要改回测试环境。** `middleware/` 下 bytebase、jumpserver、magpie、new-api、wedata-insight、wedata-ci、seaweedfs、dagster 只有生产环境，没有测试部署，多数是内网部署。不要为了套用「先测试环境再发布审批」给它们补测试环境。2026-12-23 核对时，这些任务的发布页仍会列出「测试环境」：除 seaweedfs 没有 `ops-targets.json`、按默认显示外，其余任务的发布元数据仍是 `enableProd: true`。流水线本身不部署测试。页面按只有生产环境改完后，不要改回去。`jenkins-platform` 有测试轨，但测试轨只编译打包、不部署。
- 测试环境：任意非主分支（无需发布说明）；生产环境：锁 `main`/`master`，先部署测试环境 → **发布审批**（全部全局 `admin` ∪ `<项目>-管理员` `ProdRelease` ∪ `PROD_RELEASERS`，不排除本人）→ 部署生产。统一由共享库 `prodApprovalGate` 控制与审计（弹窗列「可批准人」，无权限者点批准页面提示「没有权限批准发布」，脚本在 `userContent/martech-zh-global.js`）：审批绑定 sha / 目标 / 镜像 / digest（不一致 `BLOCKED_APPROVAL_MISMATCH`）；审计三路落盘（任务目录 `prod-release-audit.jsonl`、集中目录 `/var/jenkins_home/audit/prod-release/`、归档 `prod-release-audit.json`）；拦截空说明及 `Restart from Stage` 绕过。
- 术语：测试环境 / 生产环境 / 发布审批 / 测试发布 / 生产发布 / 批准发布。参数由 `cdParams` 统一生成，项目 Jenkinsfile 不写 `properties`；高级选项 `FORCE_BUILD` / `BACKUP_ONLY` / `DRY_RUN` 只给管理员 / 项目管理员。新任务或改配置后先 `DRY_RUN` 演练。
- 配置三层合并（共享库 `resources/cd/`）：`company.yaml` → `stacks/<栈>.yaml` → `targets.yaml` → 项目 Jenkinsfile，后者覆盖前者；项目 Jenkinsfile 只写差异。中间件的 compose 可内联在 Jenkinsfile（`composeText`），不另建仓库。
- 打包只在 build worker（01/02/03/04/05，必须一致，见 `shared/docs/节点说明-build-worker.md`）。155 和目标机不打包。
- 生产镜像在发布审批前打好，审批后只拉取。
- 镜像命名：`<仓库名>:<git-sha7>-<arch>`，arch 只写 `amd64` / `arm64`。
- Dockerfile、compose 在业务仓，跟代码走。
- 迁表策略：PHP 项目由共享库 `phpImageSettings.groovy` 按 `migrationMode` 控制（`laravelProjects = ['vega-server', 'pollux', 'phact', 'deneb', 'fusionhub', 'proxima', 'spica', 'crp-server']` 默认 `'laravel'` 在切容器前自动执行 `php artisan migrate --force`；其余默认 `'bytebase'`，可在 `Jenkinsfile` 传 `migrationMode` 覆盖）。Go/Python/Next 默认不迁表或走 Bytebase（有 `bytebase/` 目录时）。
- 外网出口：155、build worker（01～05）和 `mac-01` 宿主机均运行 `mihomo`（`Meta` TUN 透明代理，`198.18.0.1/30`，`/etc/mihomo/config.yaml`，排除 `10.0.0.0/8`、`100.64.0.0/10`、`172.16.0.0/12`、`192.168.0.0/16`，国内直连）；Jenkins / agent 容器内不配 `HTTP(S)_PROXY` 环境变量。
- 正式机：`10.0.10.5`、`10.0.10.6`；martech 正式 Tailscale `100.105.26.78`（CD 用 `deployLabel: build`，worker 可登 8722）。`crp-server` 正式在 `ECS-01`（Tailscale `100.117.56.110`，容器栈 `crp-server-{app,worker,scheduler,redis}` 监听 `8186`，宿主机 Nginx 终止 `https://p.moyoung.com` 后反代；宿主机 PHP-FPM 保留作回滚）。
- 配置文件：测试环境项目用户可改；生产环境仅项目管理员。

## AI 红线

- **Git 署名**：代用户提交一律 `git -c user.name=kerr -c user.email=kerr@moyoung.com commit`。本仓已设仓库级署名；共享库 mirror 不设默认署名，每次写 `-c`。禁止 `kerr-ai`、`kiro`、`r18*`、`jenkins-*`、`ci`、`ops`、`go-image-*`、`root`、`*@local` 等，也不要加 `Co-authored-by: Cursor`。规则见通用规则「提交署名」。
- **Jenkins 账号**：建任务、触发构建、调 API 默认用 kerr（`secrets/jenkins.env` 的 `JENKINS_USER` + `JENKINS_API_TOKEN`）；不新建用户。未经用户明确授权不用 admin，**经用户明确授权后可使用 admin**（未配置或未提供 admin 凭据时停下交由用户操作）。
- 未经用户明确授权不推 `main`/`master`；**经用户明确授权合并后可普通合并并推送 `main`/`master`**。始终禁止强推，始终不代点「批准发布」。
- 改权限、新建任务、动线上方案前，先给清单并经用户同意，先备份。
- 不在文档、提交、构建日志里写明文密码、token、webhook；凭据只写文件名。
- Jenkins 任务描述是公共面板，不写调试状态。
- 重构项目（如 spica）的业务仓代码和部署文件原样用，不改。
- 动 `10.0.10.5` 上别的项目容器前先问用户。

## Mac 注意

- 155：`ssh -i ~/AutoTestTools/Secrets/Ssh/id_ed25519_jenkins155 -o IdentitiesOnly=yes hadoop@10.0.30.155`。
- 生产环境 10.0.10.5 只能从 155 的 Jenkins 容器跳，见 `shared/docs/访问凭据与登录方式.md`。

## 重启后必查

每次重启 Jenkins（含 `jenkins-platform` 发布插件）之后，查 `config.xml` 里 `ProdRelease`（约 26）和 `TestRelease`（约 47）还在不在，或看日志 `[role-guard]`；丢了项目管理员批不了发布。恢复办法见 `shared/docs/权限分配说明.md`「权限丢失时恢复」。
