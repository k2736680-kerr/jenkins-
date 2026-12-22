# 固件黑名单测试用例（DaFit · 测试环境）

**文档版本**：v1.0  
**适用环境**：`https://alnair-test.aiwriter.today`  
**应用**：DaFit（测试环境 alnair 默认 `ad_quanta.app_id`）  
**更新日期**：2026-12-11  

---

## 1. 测试范围

| 项 | 说明 |
|---|---|
| 业务功能 | 应用 / 广告位 / 中介组三层 **固件黑名单**（`firmware_blacklist`，软件代码） |
| 主验证接口 | `GET /alnair/v3/ad-config` |
| 辅助接口 | `v2/ad-config`、`v1/v2/query-info`、`POST /alnair/v2/load-ad` |
| 后台系统 | Ad-Quanta / martechmng-be 测试环境（`service-test.aiwriter.today`） |
| 不在范围 | Redis **设备黑名单** API（`set-blacklist` / `delete-blacklist`） |

---

## 2. 环境与服务参数

| 参数 | 值 |
|---|---|
| Base URL | `https://alnair-test.aiwriter.today` |
| **appId** | `15A109DD1340939E5A13D05D86E5E711` |
| **MAC** | `FF:F7:58:25:F8:90` |
| **locale** | `df-US`（不要用 `zh-CN` 做黑名单结论） |
| 配置生效等待 | 后台每次保存后 **≥7 分钟** 再请求（中介缓存 TTL 约 6 分钟） |
| 公网请求建议 | 加 `X-Forwarded-For: 8.8.8.8`，避免 IP 改写 locale |

---

## 3. 测试固件与软件代码

解析规则：版本须为三段 `MOY-{代码段}-{版本号}`，取中间段去掉末位字符。

| 完整 version | 软件代码 | 用例用途 |
|---|---|---|
| `MOY-9233-2.0.2` | **923** | 应用级拉黑 / 恢复 |
| `MOY-NF1-1.0.3` | **NF** | 放行对照、广告位覆盖 |
| `MOY-VKI1-1.0.0` | **VKI** | 中介组级拉黑 |
| `MOY-9233`（两段） | 无法提取 | 边界：不应触发黑名单 |

---

## 4. 前置检查

| 编号 | 步骤 | 预期 |
|---|---|---|
| PRE-01 | `GET {BASE}/hello` | HTTP 200，`{"message":"Hello"}` |
| PRE-02 | `GET /alnair/v1/search-mac?mac=FF:F7:58:25:F8:90` | `code=0`，`software_code=923`，`exists=true` |
| PRE-03 | 确认后台 DaFit 应用可编辑，且测试人员有应用/广告位/中介组权限 | 可保存 `firmware_blacklist` |
| PRE-04 | 记录 **基线** v3 JSON（NF、923 各一份），保存全部 `slotId` 列表 | 供后续 diff |

**当前基线参考（黑名单未按指南配置时）**

| version | v3 `code` | slot 数 |
|---|---|---|
| MOY-NF1-1.0.3 | 0 | 26 |
| MOY-9233-2.0.2 | 0 | 26（与 NF 相同） |
| MOY-VKI1-1.0.0 | -1 | 0 |

> **注意**：`VKI` 为 `code=-1` 时，需区分 **Martech 三层黑名单** 与 **alnair 挂载 `config.yaml` 的 legacy `blacklist`（含 VKI）**；mediation 快照里应用级 `firmware_blacklist` 当前为 `[]`。

---

## 5. 通用请求模板

```bash
BASE='https://alnair-test.aiwriter.today'
APP='15A109DD1340939E5A13D05D86E5E711'
MAC='FF:F7:58:25:F8:90'
VER='MOY-NF1-1.0.3'   # 按需替换

# v3（主验证）
curl -skS -H 'X-Forwarded-For: 8.8.8.8' \
  "$BASE/alnair/v3/ad-config?appId=$APP&locale=df-US&version=$VER&mac=$MAC" | jq

# v2 ad-config（回归：指南约定 v2 不按固件黑名单藏 slot）
curl -skS -H 'X-Forwarded-For: 8.8.8.8' \
  "$BASE/alnair/v2/ad-config?appId=$APP&locale=df-US&version=$VER&mac=$MAC" | jq

# v1 query-info
curl -skS "$BASE/alnair/v1/query-info?locale=df-US&version=$VER&mac=$MAC" | jq

# v2 query-info
curl -skS "$BASE/alnair/v2/query-info?app_id=$APP&locale=df-US&version=$VER&mac=$MAC" | jq

# load-ad（需真实 ad_unit_id / slotId + Activity 活动）
curl -skS -X POST "$BASE/alnair/v2/load-ad" \
  -H 'Content-Type: application/json' \
  -d "{\"app_id\":\"$APP\",\"ad_unit_id\":\"<广告位ID>\",\"locale\":\"US\",\"version\":\"$VER\",\"mac\":\"$MAC\"}" | jq
```

---

## 6. 用例列表

### 6.1 冒烟与基线

| 用例 ID | 名称 | 前置 | 步骤 | 预期结果 | 通过标准 |
|---|---|---|---|---|---|
| FB-001 | 健康检查 | 无 | PRE-01 | HTTP 200 | P/F |
| FB-002 | 白名单 MAC | 无 | PRE-02 | 923 白名单存在 | P/F |
| FB-003 | v3 基线 NF | 黑名单未配或已清空 | v3，`MOY-NF1-1.0.3` | `code=0`，slots 非空 | 记录 slotId 列表 |
| FB-004 | v3 基线 923 | 同上 | v3，`MOY-9233-2.0.2` | 与 FB-003 一致（未配应用级 923 时） | slot 列表与 FB-003 相同 |
| FB-005 | 中文 locale | 无 | v1 query-info，`locale=zh-CN`，923 | `code=-1` | **非**固件黑名单 bug |
| FB-006 | 两段版本 | 无 | v3，`version=MOY-9233` | 不提取代码，不按黑名单拦 | 与产品定义一致 |

### 6.2 应用级固件黑名单

| 用例 ID | 名称 | 后台配置 | 步骤 | 预期结果 |
|---|---|---|---|---|
| FB-101 | 应用拉黑 923 | DaFit **应用** `firmware_blacklist`: `["923"]`；广告位/中介组跟随；保存后 **等 ≥7min** | ① v3 + `MOY-9233-2.0.2` ② v3 + `MOY-NF1-1.0.3` ③ 与基线 diff slotId | ① 拦截 ② NF 正常 ③ 923 与 NF 行为不同 |
| FB-102 | 应用级仅拦 923 | 保持 FB-101 | v3 + NF | `code=0`，slots 与基线一致 |
| FB-103 | 应用级恢复 | 应用 `firmware_blacklist`: `[]`；等 ≥7min | v3 测 923、NF | 均恢复基线 |
| FB-104 | load-ad（923） | FB-101 生效；已有 Activity 与真实 `ad_unit_id` | POST load-ad，923 | `code=-1`，`data:[]` |
| FB-105 | v2 回归 | FB-101 生效 | v2 ad-config + 923 | 仍可有 slots（v2 未接固件黑名单） |
| FB-106 | v2 query-info 回归 | FB-101 生效 | v2 query-info + 923 | 按既有逻辑，不报固件黑名单缺陷 |

### 6.3 广告位级覆盖

| 用例 ID | 名称 | 后台配置 | 步骤 | 预期结果 |
|---|---|---|---|---|
| FB-201 | 广告位覆盖 NF | 应用仍 `["923"]`；**指定广告位** `firmware_blacklist`: `["NF"]`；等 ≥7min | v3 + 923 / NF（关注该广告位 slot） | 923 在该位放行；NF 按覆盖拦截 |
| FB-202 | 清空覆盖（豁免） | 广告位 `firmware_blacklist`: `[]`；等 ≥7min | v3 + 923 | 豁免上级，923 正常 |
| FB-203 | 跟随应用 | 广告位改回跟随应用；等 ≥7min | v3 + 923 | 再次被应用级 923 拦截 |

### 6.4 中介组级覆盖

| 用例 ID | 名称 | 后台配置 | 步骤 | 预期结果 |
|---|---|---|---|---|
| FB-301 | 中介组拉黑 VKI | **中介组** `firmware_blacklist`: `["VKI"]`；等 ≥7min | v3 + `MOY-VKI1-1.0.0` | 拦截（排除 legacy config 单独拦 VKI） |
| FB-302 | VKI 仅拦 VKI | 保持 FB-301 | v3 + 923、NF | 均放行 |
| FB-303 | 层级优先 | 按指南配应用/广告位/中介组 | 按序改配置并各等 ≥7min | 中介组细于广告位细于应用 |

---

## 7. 结果记录表

| 用例 ID | 执行时间 | 后台配置摘要 | HTTP/业务 code | slot 数 / 关键 slotId | 与基线 diff | 结果 P/F | 备注 |
|---|---|---|---|---|---|---|---|
| FB-003 | | 基线 | | | — | | |
| FB-004 | | 基线 | | | 同 FB-003 | | |
| FB-101 | | 应用 923 | | | | | |
| FB-102 | | | | | | | |
| FB-103 | | 应用清空 | | | | | |
| FB-201 | | 广告位 NF 覆盖 | | | | | |
| FB-202 | | 广告位 [] | | | | | |
| FB-301 | | 中介组 VKI | | | | | |

---

## 8. 缺陷判定说明

| 现象 | 是否记缺陷 |
|---|---|
| v3 + df-US，应用已配拉黑 923，等 ≥7min 后 923 仍与 NF 同 slot | **是** |
| v3 已少 slot，但 v2 ad-config 仍多 slot | **否**（指南约定） |
| v2 query-info 仍返回数据 | **否** |
| `zh-CN` 返回 -1 | **否**（区域策略） |
| load-ad「没有匹配的广告活动」且无 Activity | **待确认** |
| 把 `set-blacklist` 与后台固件黑名单混测 | **测试方法错误** |

---

## 9. 相关文档

| 文档 | 路径 |
|---|---|
| 接口测试报告（含基线实测） | 同目录 `固件黑名单测试报告-20261211.md` |
| alnair 接入与测试环境说明 | 同目录 `接入方案.md` |

---

## 10. 修订记录

| 版本 | 日期 | 说明 |
|---|---|---|
| v1.0 | 2026-12-11 | 初版：DaFit appId、FB-001～FB-303、记录表与 curl 模板 |
