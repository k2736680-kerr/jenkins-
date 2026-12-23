# Jenkins 自动化

公司 Jenkins 流水线的文档和线上脚本快照。AI 接手先读 `AGENTS.md`。

## 先读

| 文件 | 内容 |
|---|---|
| `shared/docs/所有项目通用规则.md` | 所有项目都按这个做 |
| `shared/docs/新项目接入清单.md` | 新项目接入步骤 |
| `shared/docs/目标机清单.md` | 测试 / 生产 / 备用目标机（对应共享库 `targets.yaml`） |
| `shared/docs/访问凭据与登录方式.md` | 怎么登机器、调 Jenkins API |
| `shared/docs/权限分配说明.md` | 给人分配项目权限 |
| `shared/docs/固定动作说明.md` | 侧栏「运维」「配置文件」 |
| `shared/docs/代码仓库清单.md` | 各项目仓库、端口、服务器 |
| `shared/docs/PHP项目接入指南.md` | 给外部同事：PHP 项目接入 Jenkins 的完整说明 |
| `shared/docs/新项目接入提示词模板.md` | AI 出接入提示词：先核对什么、填空表、完整模板 |
| `shared/docs/方案-Next基础镜像.md` | Next 的 node-build / node-runtime（还没推进仓） |

## 目录

```text
jenkins-/
├── AGENTS.md                   AI 持久记忆：线上位置、铁律、红线
├── README.md                   本文
├── projects/<项目>/
│   ├── 接入方案.md              唯一手册
│   └── Jenkinsfile             线上任务脚本快照
├── projects/k3s-migration/     ADQ-656 评估与 PoC
├── shared/
│   ├── docs/                   通用文档
│   ├── jenkins-library/        共享库快照（见 _SNAPSHOT.txt）
│   ├── jenkins-init/           155 启动脚本副本、worker 基线检查
│   ├── node-base/              Next 基础镜像 Dockerfile 和构建脚本（未推仓）
│   ├── jenkins-ops-report/     插件源码
│   ├── platform-unify/         统一重构：生成 / 切换工具、验收记录、切换步骤
│   └── jenkins-dingtalk-oidc/  钉钉登录服务源码副本
└── secrets/                    账号密码（git 忽略）
```

## 项目

| 项目 | Jenkins 任务 | 语言 |
|---|---|---|
| martechmng-be | `ad-products/martechmng-be` | Go |
| activity-core | `ad-products/activity-core` | Go |
| vega-api | `biz-products/vega/vega-api` | Go |
| sirius-proxy | `biz-products/sirius/sirius-proxy` | Go |
| moy-requestly | `biz-products/moy-requestly` | Next.js |
| vega-server | `biz-products/vega/vega-server` | PHP |
| weather-api | `biz-products/weather-api` | Go |
| fusionhub | `biz-products/fusionhub` | PHP |
| deneb | `biz-products/deneb` | PHP |
| phact | `biz-products/phact` | PHP |
| pollux | `biz-products/pollux` | PHP |
| proxima | `biz-products/proxima` | PHP |
| sirius-grpc | `biz-products/sirius/sirius-grpc` | PHP（Hyperf） |
| alphecca-grpc | `biz-products/alphecca-grpc` | PHP（Hyperf） |
| spica | `biz-products/spica/spica`、`spica-go` | PHP + Go |
| crp-server | `biz-products/crp-server` | PHP |
| python-insight | `ai-products/python-insight` | Python |
| activity-web | `ad-products/activity-web` | 前端静态站（测试环境 R2） |
| martechmng-fe | `ad-products/martechmng-fe` | 前端（Vercel） |
| jenkins-platform | `middleware/jenkins-platform` | Jenkins 插件 + Groovy + Docker |
| bytebase / jumpserver / new-api / wedata-insight / magpie | `middleware/<名>` | 中间件（compose） |
| seaweedfs / wedata-ci / dagster | `middleware/<名>` | 各自脚本，发布、审批、演练与当前方案一致 |
| mediation-sdk | `app-products/mediation-sdk/android`、`ios` | SDK 打包发布，见 `projects/mediation-sdk/` |
| Flutter App | `app-products/…` | Flutter（见 `projects/flutter-ci/`） |

外部同事接入 PHP 项目：`shared/docs/PHP项目接入指南.md`。

旧方案、旧脚本已删除，需要时从 git 历史找回。
