---
name: Config CD via Jenkins
overview: 为 martechmng-be 增加与代码 CD 分离的「配置发布」通道：开发在 Jenkins 改 config.yaml（及白名单 compose 环境变量），校验后只下发并重启当前镜像，不重建、不跑单测；测试服开发可发，正式服仍需 admin。
todos: []
isProject: false
---

# Jenkins 配置发布完整方案（与代码 CD 分离）

## 背景与结论

- 线上真正常改的是 stack 里的 [`config.yaml`](prod-env-deploy.sh)（外挂只读进容器）；`docker-compose` 在正式侧由 [`prod-env-deploy.sh`](prod-env-deploy.sh) 写出，主要是镜像名 + 挂载 + `OTEL_*` 环境变量。
- **改配置 ≠ 改代码**：不打镜像、不跑 `make test-ci`、不走 GitHub PR。只做：校验 → 备份 → 写入 → 用**当前已运行镜像** `compose up` → 健康检查 → 失败回滚配置。
- 开发**不上服务器**；所有写入经 `jenkins-ops`（与现网 deploy 同一跳板/权限模型）。
- 配置含库密码等密钥：**不回写应用仓** `martechmng-be`；版本留在 stack 备份目录 + Jenkins 构建日志/产物。

默认范围（按你们现状定死）：

1. **主：整份 `config.yaml`**（Jenkins 文本框或文件参数）
2. **辅：compose `environment` 白名单**（如 `OTEL_`*、`OTEL_SDK_DISABLED`），禁止改挂载/端口/`network_mode`/任意自由 compose

## 总流程

```mermaid
flowchart TD
  dev[开发打开配置Job] --> fill[粘贴或上传 config.yaml<br/>可选填白名单 env]
  fill --> gateTest{目标环境}
  gateTest -->|test| validate[YAML解析 + 必填键校验]
  gateTest -->|prod| admin[admin 输入批准]
  admin --> validate
  validate --> backup[备份当前 config / env 快照]
  backup --> write[写入 stack]
  write --> restart[沿用 current-image compose up]
  restart --> health[健康检查]
  health -->|失败| rollback[恢复备份并重启]
  health -->|成功| notify[钉钉通知 + 保留审计]
  rollback --> notify
```

与代码 CD 对比：

| | 代码 CD `martechmng-be-ci` | 配置 CD（新建） |
|--|--|--|
| 触发 | GitHub push / 测发审批 | Jenkins 手动「发布配置」 |
| 构建 | 单测 + 打镜像 + push | **无** |
| 产物 | 新镜像 tag | 仅更新 stack 文件 |
| 测试服权限 | authenticated 测发 | 同：有项目权限即可 |
| 正式服权限 | admin | **仅 admin** |
| 失败回滚 | 回上一镜像 | 回上一份 `config.yaml`（及 env 快照） |

## Job 设计

新建独立任务 `**martechmng-be-config**`（不要塞进代码流水线，避免和 verify/deploy 搅在一起）。

参数：

- `TARGET`：`test` | `prod`
- `CONFIG_YAML`：多行文本（或 `CONFIG_FILE` 文件参数二选一，优先文件）
- `COMPOSE_ENV_JSON`：可选，JSON 对象，仅白名单键，例如 `{"OTEL_SDK_DISABLED":"false"}`
- `CHANGE_NOTE`：必填说明（谁改、为何改）
- `DRY_RUN`：只校验+打 diff，不写盘

权限（沿用现矩阵）：

- Job：`authenticated` 不可见，除非 admin 把用户加成项目成员（与 `martechmng-be-ci` 同一套）
- 成员：可对 `TARGET=test` 执行
- `TARGET=prod`：Pipeline `input` + `submitter: admin`（与正式发布一致）

## 校验规则（替代「测试构建」）

不做编译/单测；用配置门禁：

1. YAML 可解析（PyYAML）
2. 必填块存在：至少 `database`（host/user/name 等，对齐 [`test-env-deploy.sh`](test-env-deploy.sh) 现有解析）
3. 禁止空文件、禁止删掉整个 `database` / 明文把生产库指到明显测试占位（可先做软警告）
4. `COMPOSE_ENV_JSON` 键必须 ∈ 白名单；值仅字符串
5. `DRY_RUN` 输出与当前线上文件的 unified diff（脱敏：password/authorization 等替换为 `***`）

## 下发与重启（ops 脚本）

新增 [`jenkins-ops`](test-env-deploy.sh) 命令，例如：

- `config-deploy`：stdin 收 `TARGET`、`CONFIG_YAML`、可选 env、操作者、BUILD_URL
- `config-rollback`：恢复最近一份备份

行为：

- **test（155）**：`STACK=/data/stacks/martechmng-be`
  - 备份：`config.yaml.bak.<timestamp>`（保留最近 N 份，如 20）
  - 写入 `config.yaml`（权限 600）
  - 若有 env：写 `compose.override.env` 或再生薄 compose（**保持**仅 `config.yaml`+`admob` 挂载，镜像用 `current-image`）
  - `docker compose up -d --force-recreate`（**不** `docker build`）
  - 健康检查：沿用现 `:8082` 探测逻辑
  - 失败：还原备份 config/env 再 up
- **prod**：155 上 `ssh deploy@prod` 同等操作；**仍不**经应用 Git；密钥文件权限保持 600

正式侧今日 compose 内仍有明文 `OTEL_EXPORTER_OTLP_HEADERS`（见 [`prod-env-deploy.sh`](prod-env-deploy.sh) L99）——配置 Job 落地时顺手改为：敏感头从 Jenkins Credential / 文件注入，不在 Job 参数里回显。

## 审计与通知

- Jenkins：归档脱敏后的 diff、`CHANGE_NOTE`、操作者、TARGET
- 机器：`STACK/config-history/` 备份
- 钉钉：`【配置已更新】环境 / 操作者 / 说明 / 构建链接`；失败同样通知

## 明确不做

- 不把生产 `config.yaml` 提交进 `martechmng-be` 应用仓
- 不开放自由编辑整份 compose（防挂载被改回 `static/data` 盖住镜像）
- 不给开发 SSH / sudo
- 配置变更不触发 unit-tests / 镜像构建

## 实现步骤

1. **ops**：实现 `config-deploy` / `config-rollback`（test 先通，再接 prod SSH）
2. **Jenkinsfile / 小库**：`martechmng-be-config` Pipeline（参数、prod input、调 ops、钉钉）
3. **权限**：任务矩阵与 `martechmng-be-ci` 同策略（成员测发配置；正式 admin）
4. **加固**：prod compose 生成改为凭证注入 OTEL header；参数日志脱敏
5. **验收**：
   - 开发改测试配置 → 无镜像构建日志 → 服务按新配置起来
   - 故意坏 YAML → 拒绝写入
   - 健康检查失败 → 自动恢复旧配置
   - 开发点正式 → 被拒；admin 可通过
   - DRY_RUN 只出 diff 不改线上

## 关键现有文件

- 参考下发/健康/回滚：[`test-env-deploy.sh`](test-env-deploy.sh)、[`prod-env-deploy.sh`](prod-env-deploy.sh)
- 调度入口：现有 `jenkins-ops-dispatch.sh` 增白名单命令
- 权限：现 `martechmng-be-ci` 项目矩阵 + `prodApprovers=admin` 模式
- 文档：在交接/权限说明中增加「配置 CD」一节，与代码三步 CD 并列