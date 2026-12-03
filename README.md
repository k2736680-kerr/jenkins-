# Jenkins 自动化 · 入口

> 更新：2026-11-27。**只读这里列出的文件。** `_历史归档/` 里是过期内容，不要参考。

## 接手先读（按顺序）

| # | 文件 | 看什么 |
|---|---|---|
| 0 | `shared/docs/所有项目通用规则.md` | **所有项目都按这个做**（打包只在 worker、两条分支、两张镜像……） |
| 0.5 | `projects/vega-api/接入方案.md` | **vega-api 已上线可归档**（§0 结论 + 怎么发）；定稿 `projects/vega-api/定稿/` |
| 0.6 | `projects/martechmng-be/接入方案.md` | **martech 已切流可归档**；定稿 `projects/martechmng-be/定稿/` |
| 1 | `projects/vega-server/发布方案.md` | **§0 现状、§00 已定的决定（不要再问用户）**；PHP 方案（暂停中） |
| 2 | `shared/docs/访问凭据与登录方式.md` | 怎么登每台机器、Jenkins API 怎么调 |
| 3 | `projects/vega-server/完整发布方案-对齐martech.md` | 所有项目通用的 test / main 双分支流程 |

账号密码在 `secrets/`（git 忽略）。

## 当前状态（一句话）

- **vega-api：已归档可用**（镜像内编译；正式 **`10.0.10.5:8090`**；钉钉开；Job `@master`）。手册 `projects/vega-api/接入方案.md`。自动触发仍欠仓库 webhook（见手册 §1）。
- **martechmng-be：已切流可用**（正式 Tailscale **`100.105.26.78:2053`**；CD 走 `build`；钉钉开；Job `@master`；`#165` 验收）。手册 `projects/martechmng-be/接入方案.md`。
- **节点**：**155** = 原 worker-06（`test-host`，运维用）；build = 02/03/04/05（01 已删；04 从旧 deploy 跳板改入 build）。4 台标准见 `shared/docs/节点说明-build-worker.md`。
- **vega-server：仍暂停中**（2026-11-21）。动 `10.0.10.5` 上非本方案容器前先问用户。
- **共享库**：155 mirror 的 `go-image` 已合入 `master`；cron 推 GitHub `master`。

## 目录

```text
jenkins自动化/
├── README.md                       本文
├── projects/
│   ├── vega-server/
│   │   ├── 发布方案.md              ★ 唯一方案 + 现状 + 决定
│   │   ├── 完整发布方案-对齐martech.md   通用流程
│   │   └── 定稿/                    成品文件（Dockerfile、compose 模板、部署脚本、入口、目标 Jenkinsfile）
│   ├── martechmng-be/               Go 项目（已切流）；手册 接入方案.md
│   ├── vega-api/                    Go 已上线；正式+备用同步；手册 接入方案.md
│   ├── fusionhub/                   PHP 已切流；迁 docker/；手册 接入方案.md
│   ├── k3s-migration/               ADQ-656：Linear 回复报告 + 可行性评估 + PoC
│   └── sirius-proxy/
├── shared/
│   ├── docs/                        访问凭据、目录挂载端口日志标准、服务器目录标准、新项目接入清单、mac 节点
│   ├── jenkins-library/             155 上共享库的只读快照（不要在这里改，见 _SNAPSHOT.txt）
│   ├── jenkins-init.groovy.d/  jenkins-ops-report/  jenkins-dingtalk-oidc/  scripts/
├── secrets/                         账号密码（git 忽略）
└── _历史归档/                       过期内容
```

## 一句话记住方案

- 两条分支：`test` 发测试服；`main` 发测试服 → 审批 → 正式服。
- 两层镜像：基础镜像（PHP + 扩展）很少打，应用镜像每次打，`FROM` 基础镜像。
- 测试服 amd64、正式服 arm64：同一提交打两张，部署前自动对比。
- 镜像命名（所有项目）：`<仓库名>:<git-sha7>-<arch>`，例 `vega-server:4775b8f-arm64`。
- 一个容器：nginx + php-fpm + 代码，bash `wait -n` 管进程。
- 日志走 stdout/stderr → Docker → OTel。镜像仓库按部署机器所在地选：国内广州，海外新加坡。
- 审批正式只有 Jenkins admin 角色能点。AI 不改权限、不新建任务。
