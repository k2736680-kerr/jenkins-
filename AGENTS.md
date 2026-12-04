# Jenkins 自动化文档仓 · Agent 持久记忆

> GitHub：`k2736680-kerr/jenkins-`（`~/AutoTestTools/Projects/jenkins自动化`）

## 是什么

Jenkins/CD **文档 + 方案 + 只读共享库快照**，不是在线上直接改 Jenkins 的代码仓。  
2026-12-02 14:40 按 Jenkins 实际构建核对：vega-api、martechmng-be、vega-server、fusionhub、deneb、pollux、proxima、sirius-proxy、alphecca-grpc、sirius-grpc、phact（#21，`dac391f-arm64`）测试 + 正式都已发布（共 11 个）；volcengine-web / moy-requestly 仓库未找到（见 `shared/docs/代码仓库清单.md`）。

2026-12-02：vega-api、vega-server 已从 `moyoung-service/vega/` 移到 `moyoung-service/` 下（vega 文件夹已删）。Jenkins 首页只留 2 个文件夹 `Ad-Quanta`（内含 `martechmng-be-ci`）和 `moyoung-service`。agena-build/agena-release/Mario-test1 已删（配置备份在 `secrets/jobs-backup-20261202/`）。martech webhook 的 JOB 已改为 `ad-products/martechmng-be-ci`（155 上原文件备份 `.bak-20261202`）。

权限：2026-12-02 改为按项目分配，见 `shared/docs/权限分配说明.md`（新人看不到项目，项目用户/项目管理员/admin 三层）。AI 不得擅自改角色分配。

固定动作：2026-12-02 任务侧栏「运维」（测试服/正式服 查看日志、健康检查、重启）和「配置文件」（项目管理员），插件 martech-ops-report 1.36，见 `shared/docs/固定动作说明.md`。构建参数不再有 ACTION。vega-server（`@v5`）未接入；martech 已统一。

2026-12-03：Jenkins 文件夹 `Ad-Quanta` 已被人改名为 `ad-products`（12-02 23:02，改名人查不到），另有空文件夹 `ai-products`。martech 任务现为 `ad-products/martechmng-be-ci`；角色范围和 webhook 已同步（备份 155 `config.xml.bak-adproducts-20261203`、`martech-github-hook.groovy.bak-adproducts-20261203`）。**改文件夹名会让角色范围和 webhook 失效，改名后要同步。**

## 接手顺序（必须）

1. `shared/docs/所有项目通用规则.md`
2. `projects/vega-api/接入方案.md`（**已上线手册 · §0 归档结论**；定稿 `projects/vega-api/定稿/`）
3. `projects/martechmng-be/接入方案.md`（**已切流手册 · §0**；定稿 `projects/martechmng-be/定稿/`）
4. `shared/docs/新项目接入清单.md`（新项目 / 迁新模板的唯一步骤，2026-12-01 重写）
5. `shared/docs/访问凭据与登录方式.md`（SSH/Jenkins API 方法，**不含明文**）

**不要**把 `_历史归档/` 当真相；过期 IP 可能只留在归档里。  
**线上共享库真相**在 155：`/data/volumes/jenkins/jenkins-library-mirror` 分支 **`master`**（2026-12-01 晚 tip `a04add5`；vega-server 用 `@v5`，其余 Job 用 `@master`，版本规则待与 Frank 定；标签会被人移动，只作回退参考；本仓 `shared/jenkins-library/` 可能滞后，勿当最新）。

## 目录

```text
projects/          # 各业务发布方案与定稿
shared/docs/       # 通用规则、端口目录标准、Mac 节点说明
shared/jenkins-library/   # 155 镜像只读快照（见 _SNAPSHOT.txt，不在此改线上）
secrets/           # gitignore：servers.env、jenkins.env 等
```

## 方案铁律（摘要）

- 分支：`test` → 测试；`main`/`master` → 测试 → **人工审批** → 正式。
- 镜像：基础 + 应用；异构则同 commit 打 amd64/arm64，审批后只 pull 不重编。
- **镜像命名（所有项目，通用规则 §5）**：`<仓库名>:<git-sha7>-<arch>`，例 `vega-server:4775b8f-arm64`。不用 x86、不带 `linux-`、不带构建号。旧 `-b构建号` 已废弃。
- **应用 Dockerfile + compose 进业务仓、跟代码走**；基础镜像（go-runtime）仍共用。vega-api / martech：**镜像内多阶段编译**（`goImageFromDockerfile`）。
- vega / martech CD：`requireAiReview=false`；martech 向 test/master 的 PR 仍等 bot `No findings` 再经 hook 触发。
- Worker 不能直连 Docker Hub/gcr；镜像在火山引擎仓；buildx 在 worker 上装系统级插件（Jenkins agent 用户 `gnillor`）。build 池 worker-02/03/04/05 必须完全一样（镜像加速、编译镜像、运行镜像、模拟器），标准和检查见 `shared/docs/节点说明-build-worker.md`。
- 正式机 IP 以文档为准（旧 `10.0.10.14/15` 已废弃，现 `10.0.10.5` / `10.0.10.6`）；改文档须全仓搜旧 IP。martech 正式为 Tailscale `100.105.26.78`。
- 线上共享库路径：`/data/volumes/jenkins/jenkins-library-mirror`（容器内），非本仓 `shared/jenkins-library/`。

## AI 红线

- **Git 署名（硬性）**：代用户提交（业务仓、共享库 mirror、本仓 `jenkins-`）一律  
  `git -c user.name='kerr' -c user.email='kerr@moyoung.com' commit ...`  
  **禁止**自造署名：`kerr-ai`、`kiro`、`r18`、`r18-patch`、`jenkins-ci`、`jenkins-bot`、`jenkins-lib`、`go-image-*`、`ops`、`ci@local`、`kerr@local`、`root` 等。邮箱只用 `kerr@moyoung.com`（`kerr@kerrdeMac-mini.local`、`*@local` 都不行）。
  - 本仓 `jenkins-` 已设仓库级 `user.name=kerr`、`user.email=kerr@moyoung.com`。共享库 mirror **不设**默认署名（别人的提交不能冒用 kerr），每次显式写 `-c`。
  - 共享库 mirror 有 `.mailmap`（`5789c3b`）：把历史上 AI 用过的署名显示成 kerr。新增乱署名不要往里补，直接用对的名字。`root <root@szp-01.localdomain>` 来源不明（10.0.10.5 上用 root 提交的），不映射。
  - Jenkins 按提交作者认人（2026-12-03 设置）：Git 插件「按邮箱建账号」+「同邮箱用已有账号」都开。提交邮箱等于某人 Jenkins 资料里的邮箱，就算到这个人头上；对不上会新建一个以邮箱为名的账号。已配：kerr=`kerr@moyoung.com`、Frank=`gump.zeng@gmail.com`、陈飞扬=`chenfeiyang77@qq.com`。新同事的提交邮箱在他的 Jenkins 资料「邮箱」里填上，就不会多出账号。
  - 多出的没人登录、没分配角色的账号可以删（2026-12-03 删了 noreply、root、chenfeiyang77、gump.zeng、joel、sherry；备份 155 `/home/hadoop/jenkins-job-backup/users-bak-20261203.tgz`）。joel、sherry、GitHub 网页合并（noreply）、root 的提交再进构建时还会出现。
- **禁止**未经书面方案与用户确认：改 Jenkins 权限、新建 Job、执行全量上线。
- **Jenkins 账号（硬性）**：建任务、触发构建、调 API 一律用 kerr（`secrets/jenkins.env` 的 `JENKINS_USER` + `JENKINS_API_TOKEN`），构建记录要显示 kerr。**不用 admin**，**不新建 Jenkins 用户**。kerr 做不了的（脚本控制台等）停下告诉用户。
- **禁止**在 AGENTS/README/提交里写明文密码、token、webhook。
- 凭据只引用文件名：`secrets/servers.env`、`secrets/jenkins.env`；SSH 钥在 `~/AutoTestTools/Secrets/Ssh/`（本机，不进 git）。
- vega-api：**已归档可用**。镜像内编译；compose 在业务仓 `docker/`，容器 `vega-api-app` / `vega-api-cleaner`；正式 **`10.0.10.5:8090`**（系统 Docker，非 rootless）；`testConfirm: false`（test 自动部署测服）；钉钉开。升 Go 改 Dockerfile `ARG GO_IMAGE`。自动触发需仓上配 webhook（见接入方案 §1）；未配则手工构建。**不要**本地 load 绕过仓库；`publishPort` 勿写回 `19999`。
- martechmng-be：**已切流可用**。正式 **`100.105.26.78:2053`**；CD `deployLabel: test-host`（**只有 155 通 Tailscale 正式机**，worker-02~05 超时；线上 Job 2026-12-01 核验仍是 `test-host`）；155 只做部署 SSH 和运维 ACTION，不打包；钉钉开；Job `@master`。**不要**代点「发布正式服」。
- vega-server：Frank 维护（`@v5`，正式 18001 + 备用 mini 60001）。动 `10.0.10.5` 上别的项目容器前先问用户。
- PHP 新模板：业务仓 `Dockerfile`（TARGETARCH）+ `docker/`（compose、health.txt、4 份 conf）；CI 默认 `php-ci:composer2-r1-amd64`。任务参数用现网名字 `deploy.dockerfile` / `context` / `composeFile` / `configDir`（`useBusinessDockerfile`、`stackLayout` 已删，项目文档里残留的不要抄）。新建 Job 须用户同意。
- **重构后的项目（如 spica）**：业务仓代码和开发写好的部署文件原样用，**一律不改**；只配 Jenkins、目标机 `.env`、数据目录。模板对不上就改共享库（所有项目一起生效）或问用户。
- spica：只有测试服，准备中。仓库 GitHub `mario-moyoung/spica-server` 分支 `test`；PHP 214:8183、Go 214:8185 分栈；桶 `moyoung-test` / 域名 `moyoung-test.moyoung.com`（密钥 `secrets/tos-test.env`）。手册 `projects/spica/接入方案.md`。

## Mac 注意

- 本机没有 `jenkins-155` 别名：`ssh -i ~/AutoTestTools/Secrets/Ssh/id_ed25519_jenkins155 hadoop@10.0.30.155`；用 `git-mario` 拉仓库要 `-F /dev/null`；路径写 `~/AutoTestTools/Projects/jenkins自动化`。
- Windows 专属：部分 `probe` 脚本路径；优先读 `shared/docs` 里的 bash 版说明。

## 先读

- 根 `README.md`（一页索引）
