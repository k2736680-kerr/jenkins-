# martechmng-be 迁模板定稿（2026-11-25）

> 对齐 vega-api：应用 Dockerfile + compose 进业务仓；共享库用 `go-image`（尚未合 master）。

## 正式机地域（已实测，决定镜像仓）

| 项 | 值 |
|---|---|
| Tailscale | `100.105.26.78`（`prod` / `prod.tail12d1e7.ts.net`） |
| 主机 | `VM-8-14-opencloudos`，amd64，ssh `8722`，账号 `deploy` |
| 公网 IP | `43.133.38.87` |
| 腾讯云地域 | **`ap-singapore` / `ap-singapore-3`（新加坡，非国内）** |
| 现网镜像 | `moyoung-ap-southeast-1.cr.volces.com/ad_products/martechmng-be:…` |
| 仓库延迟（正式机拉 `/v2/`） | 新加坡仓 ~0.04s；广州仓 ~1.7s |

**结论：不能统一广州。** 测试机 155（国内）→ 广州；正式机（新加坡）→ 新加坡。同一次构建打一张 amd64，推两个仓库（标签相同：`martechmng-be:<sha7>-amd64`）。

## 已完成准备

| 项 | 状态 |
|---|---|
| M1 SSH | 公钥已写入 155 `hadoop` `authorized_keys`（注释 `jenkins-martech-test-155`）；Jenkins 凭据 **`martech-test-ssh`**（用户 `hadoop`）。私钥在本机 `D:\AutoTestTools\Data\Ssh\id_ed25519_martech_test_155`（不进 git） |
| 广州基础镜像 | 已推：`service/golang:1.26.10-alpine`、`service/alpine:3.24.4`（及误标的 `3.22` 同 digest）。`go-build:1.26.10` **不存在**，CI/多阶段用 `golang:1.26.10-alpine` |
| 广州应用仓推送 | `ad_products/martechmng-be` 探针推送成功 |

## 拷进业务仓

| 定稿 | 业务仓 `Ad-Quanta/martechmng-be` |
|---|---|
| `Dockerfile` | 仓根（替换现有；`FROM` 走广州 / build-arg） |
| `deploy/docker-compose.yaml` | 同路径（新建） |
| `deploy/docker-compose.override.example.yaml` | 同路径（示例；真 override 只放目标机） |
| `Jenkinsfile.cd-snippet.groovy` | 合并进现有 Job 的 CD 段，不是整文件替换 |

## 目标机还要放的（不进 git）

1. `/data/stacks/martechmng-be/otel.env`（600）：从旧 compose 挪出 `OTEL_EXPORTER_OTLP_HEADERS` 等机密；建议轮换 token（M7）。
2. `docker-compose.override.yaml`：按 example 分测试/正式写挂载与 OTEL endpoint / `network_mode`。
3. 正式机已有 `config.yaml`、`admob/`；测试机继续用 Projects 下路径（M10）。

## 进度（2026-11-25）

| 步 | 状态 |
|---|---|
| 业务仓分支 | `chore/go-image-migrate`（含 Dockerfile + compose） |
| PR | [#311](https://github.com/Ad-Quanta/martechmng-be/pull/311) 已 **draft + closed**，避免 hook 自动合进 `test` 冲掉旧 CD |
| 155 otel/override | 已放：`/data/stacks/martechmng-be/` 与 trial stack |
| 并行试跑 Job | `martechmng-be-ci-go-image-trial` **#6 SUCCESS**（镜像/部署链路已通；health 404 合格） |
| 试跑副作用 | #6 曾用 `projectName=martechmng-be`，compose 同名拆掉了现网 8082；**已用 `0a487cf` 拉起恢复**。定稿 trial 已改为 `projectName=martechmng-be-trial` |
| 切现网 8082 | **未做** |
| `go-image`→`master` | **未做**（`go-image` 上已补 BINARIES/`envFile` 两处小修） |

## 下一步

~~原计划：切正式 Job → 8082 → 正式机 → `go-image`→`master`。~~

**2026-11-25 11:27 暂停切换**：用户要求先不动，等 **vega 一并改完后统一切换**。

暂停时现场：
- 正式 Job `martechmng-be-ci` 已 **恢复 `@master` + 旧 CD**（避免半切换被 webhook 打到新模板）
- 测服 8082 仍为旧镜像 `…:0a487cf`（健康 404）
- 业务仓 `test` 已合入 Dockerfile/compose（`8c67cac`）；试跑与库补丁保留
- 切换稿备份：`定稿/Jenkinsfile.cutover-paused.groovy`
- 构建 #151 已 stop（切停时可能仍在跑）

恢复切换时：读本 README + `Jenkinsfile.cutover-paused.groovy` / `Jenkinsfile.cd-snippet.groovy`，与 vega 变更对齐后再动。
