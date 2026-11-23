# sirius-proxy 接入方案（基于 2026-11-13 线上实查）

> 结论先行：**今天新加的那把私钥 `git-zenglinx` 不是 Codeup 的钥匙，对本仓库无效**；Codeup 侧的 `sirius-proxy` 目前能用的仍是旧凭据 `gnillor-test`。接入本身可以立刻做，但密钥这一环需要补一步。

---

## 一、今天新增私钥的实查结果

| 项 | 实测值 |
|---|---|
| 凭据 ID | `git-zenglinx` |
| 用户名 | `zenglinx` |
| 类型 | `BasicSSHUserPrivateKey`（ED25519） |
| 私钥来源 | 直接录入（`DirectEntryPrivateKeySource`），非文件型 |
| 描述 | 空 |
| 指纹 | `SHA256:Zl8v5cfPNH70tuKisKRKQTyPUJH4JPdcyIwT+2Of91I`（ED25519） |
| 公钥 | `ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAICdFYzCAJeXtWT7UPoInoPh44aLFOk/zxSyETR0wIsFz` |
| 位置 | `credentials.xml` 第 103 行，全局凭据列表里**最后一条（第 13 条）** |
| 文件落盘时间 | `2026-11-13 14:20:25` |

`credentials.xml` 今天 14:20 的改动就是这一条，除此之外没有其他凭据被增删。

## 二、关键问题：这把钥匙打不开 sirius-proxy

用该凭据在 Jenkins 控制机上做了只读连通性测试（不回显私钥）：

| 目标 | 结果 |
|---|---|
| `git@codeup.aliyun.com:.../moyoung/sirius-proxy.git` | ❌ `Permission denied (publickey)` |
| `git@codeup.aliyun.com:.../agena.git`（已知可读的仓库） | ❌ `Permission denied (publickey)` |
| `git@github.com:Ad-Quanta/jenkins-library.git`（走 443） | ✅ 正常返回 `1324828…` |
| `git@github.com:Ad-Quanta/martechmng-be.git`（走 443） | ✅ 正常返回 `1e641f4…` |

即：**这是一把 GitHub 钥匙，不是在 Codeup 上注册过的钥匙。**
连 `agena` 这种全组都能读的仓库都被拒，说明它既不是 Codeup 账号密钥，也没有被加成该仓库的部署密钥。

### 两种补法（二选一，都很快）

- **A. 走 Codeup 部署密钥（推荐，最小权限）**：在 `moyoung/sirius-proxy` 仓库 → 设置 → 部署密钥，加入上面的公钥（只读即可）。加完这把 `git-zenglinx` 立刻可用，无需改 Jenkins。
- **B. 绑到 Codeup 账号**：把公钥加到有该仓库读取权的 Codeup 账号下（SSH 公钥）。影响面比部署密钥大，不推荐。

> 顺带提醒：目前 `sirius-proxy` 是**用 `gnillor-test` 才读得动的**。`gnillor-test` 是 agena 的共用钥匙，拿它接新仓库会让权限边界变糊。等 A 做完，应把新任务切到 `git-zenglinx`。

## 三、sirius-proxy 仓库画像

| 项 | 值 |
|---|---|
| 远端 | `git@codeup.aliyun.com:5f53a99c6207a1a8b17fadc3/moyoung/sirius-proxy.git` |
| 默认分支 | `main`（**只有 `main` 一个分支**） |
| 最新提交 | `32bd8c1` Mario 2026-10-20 `fix(config): 更新七牛云CDN域名` |
| 语言/框架 | Go 1.23.1（`toolchain go1.23.5`）+ Gin 1.10 + MySQL |
| 文件数 | 30 |
| Dockerfile | **没有** |
| 测试 | 30 个 `func Test`，全部基于 `httptest`，不依赖数据库 |
| 外部依赖 | MySQL、`AGENA_HOST/AGENA_UDP_PORT`（UDP 上报） |
| 端口 | `SERVER_PORT`，缺省 `8080` |

服务读取的环境变量（全量 10 个）：

```text
SERVER_PORT  DB_HOST  DB_NAME  DB_USER  DB_PASSWORD
DES3_KEY  DES3_IV  AGENA_HOST  AGENA_UDP_PORT
LOGGING_ENABLED（README 提到，代码里以 DB 配置为主）
```

`Makefile` 只有 `build / clean / deps / run / help`，**没有 `test` 或 `test-ci` 目标**。这一点必须注意：共享库 `goSettings` 的默认 `testCmd` 是 `make test-ci`，直接套会失败，要显式改成 `go test ./...`。

## 四、和现有流水线模板的三处不匹配

1. **分支模型冲突**：`goCdPipeline` 的三步发布要求 `testBranch` + `prodBranch` 两条分支（默认 `test` / `master`）。`sirius-proxy` 只有 `main`，两个参数填成同一个值时会被判定为 `prod` 轨道，测试自动部署那一步永远不会触发。→ 需要先在仓库建 `test` 分支，或先只接「验证」不做三步。
2. **测试命令**：见上，`make test-ci` 不存在，要写 `go test ./...`。
3. **没有 Dockerfile**：`goCdPipeline` 的部署链路（`jenkins-ops deploy` → `test-env-deploy.sh`）是按 martechmng-be 写死的（仓库路径、stack 名、8082 端口），不能直接复用。`sirius-proxy` 需要自己的 `Dockerfile` 和一份对应的部署脚本。

## 五、接入前还缺的输入（需要业务侧提供）

| 缺失项 | 用途 | 说明 |
|---|---|---|
| MySQL 连接信息 | `DB_HOST/DB_NAME/DB_USER/DB_PASSWORD` | 控制机 155 上**没有** MySQL 容器，也没有 3306 监听；需确认测试库地址 |
| `DES3_KEY` / `DES3_IV` | 天气接口加密 | 属于密钥，应进 Jenkins 凭据，不进仓库 |
| `AGENA_HOST` / `AGENA_UDP_PORT` | UDP 上报 | 测试环境对应值 |
| 对外域名 / 端口 | 测试环境访问入口 | 155 上 8082/8081/18090/18091/9090 已占用，建议用 8083 |
| Dockerfile | 镜像构建 | 仓库里没有，需要补 |

## 六、建议的落地顺序

1. **补密钥**：按第二节 A，把公钥加成 `sirius-proxy` 的部署密钥 → 这把钥匙即刻生效。
2. **补仓库**：加 `Dockerfile` + `Makefile` 的 `test` 目标（对齐 `go test ./...`），并建 `test` 分支。
3. **建任务**：用本目录 `sirius-proxy.Jenkinsfile` 建流水线任务（先只跑验证，部署留空）。
4. **补部署**：参照 `test-env-deploy.sh` 写 `sirius-proxy-deploy.sh`，落 `/data/stacks/sirius-proxy/`。
5. **验证**：跑一次构建，确认检出用 `git-zenglinx`、测试通过。

## 七、本次核对过的既有事实

- 共享库镜像 `/data/volumes/jenkins/jenkins-library-mirror` 与 GitHub `master` 一致（`1324828`），14:30 的定时同步 `rc=0`。
- 全局凭据共 13 条，`git-zenglinx` 是第 13 条。
- 节点标签：`build`（worker-01/02/03/05）、`deploy`（worker-04）、`test-host`（worker-06）。
- 155 上没有任何 `sirius` 相关容器或 stack，属于全新接入。
