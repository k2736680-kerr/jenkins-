# Jenkins 自动化

公司 Jenkins 流水线的文档和线上脚本快照。AI 接手先读 `AGENTS.md`。

## 先读

| 文件 | 内容 |
|---|---|
| `shared/docs/所有项目通用规则.md` | 所有项目都按这个做 |
| `shared/docs/新项目接入清单.md` | 新项目接入步骤 |
| `shared/docs/访问凭据与登录方式.md` | 怎么登机器、调 Jenkins API |
| `shared/docs/权限分配说明.md` | 给人分配项目权限 |
| `shared/docs/固定动作说明.md` | 侧栏「运维」「配置文件」 |
| `shared/docs/代码仓库清单.md` | 各项目仓库、端口、服务器 |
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
│   └── jenkins-dingtalk-oidc/  钉钉登录服务源码副本
└── secrets/                    账号密码（git 忽略）
```

## 项目

| 项目 | Jenkins 任务 | 语言 |
|---|---|---|
| martechmng-be | `ad-products/martechmng-be-ci` | Go |
| vega-api | `moyoung-service/vega-api` | Go |
| sirius-proxy | `moyoung-service/sirius-proxy` | Go |
| moy-requestly | `moyoung-service/moy-requestly` | Next.js |
| vega-server | `moyoung-service/vega-server` | PHP |
| fusionhub | `moyoung-service/fusionhub` | PHP |
| deneb | `moyoung-service/deneb` | PHP |
| phact | `moyoung-service/phact` | PHP |
| pollux | `moyoung-service/pollux` | PHP |
| proxima | `moyoung-service/proxima` | PHP |
| sirius-grpc | `moyoung-service/sirius-grpc` | PHP（Hyperf） |
| alphecca-grpc | `moyoung-service/alphecca-grpc` | PHP（Hyperf） |
| spica | `moyoung-service/spica`、`spica-go` | PHP + Go |

旧方案、旧脚本已删除，需要时从 git 历史找回。
