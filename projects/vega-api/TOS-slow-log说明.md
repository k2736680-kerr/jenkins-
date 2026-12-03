# vega-api：`[tos slow log]` 说明（给开发，不改代码）

> 2026-12-03 只读核对业务仓 `test`/`main` 与依赖 `go.mod`。运维侧不改业务代码。

## 结论

日志里的纯文本 **`[tos slow log]`**（无 requestId 时是 **`[tos slow]`**）**不是** vega-api 自己打的，而是火山对象存储 SDK 默认慢请求告警：

| 项 | 值 |
|---|---|
| 包 | `github.com/volcengine/ve-tos-golang-sdk/v2` |
| 版本 | **v2.9.10**（`go.mod`） |
| 输出 | SDK 默认 `stdLogger` → **`fmt.Println`**（stdout），不走业务 `slog` / OTel |
| 触发 | 单次 HTTP **耗时 > 500ms**，且吞吐 **< 100 KB/s**（`DefaultHighLatencyLogThreshold = 100`） |

## 业务侧初始化位置

1. `internal/app/app.go` → `App.New`：`Store: objectstore.NewTOS(cfg.TOS)`
2. `internal/objectstore/tos.go` → `NewTOS`：`tos.NewClientV2(endpoint, WithRegion, WithCredentials(...))`  
   **未**传 `tos.WithLogger(...)` / `tos.WithHighLatencyLogThreshold(...)`，因此用 SDK 默认 logger + 默认阈值。

配置来自 `internal/config` 的 `TOS_*` 环境变量（AccessKey / SecretKey / Bucket / Region / Endpoint）。

## SDK 行为（v2.9.10）

- Put/Get 等走 `roundTripperWithSlowLog`；慢了调用 `printSlowLog` → `logger.Warn(...)`。
- 前缀：`buildSlowPrefix` → 有 `x-tos-request-id` 时为 `[tos slow log] requestId: …`，否则 `[tos slow]`。
- 默认 logger（`tos/logger.go`）把 Warn 打到 **标准输出**，所以会出现在容器 `docker logs` 里，且格式不像业务 JSON 日志。

## 给开发的可选处理（需改代码时再做）

1. **接受**：慢告警有助于发现 TOS / 网络抖动；可忽略或在日志采集里单独过滤前缀。
2. **接业务 logger**：`NewClientV2(..., tos.WithLogger(adapter))`，把 SDK 日志打进 `slog`（带 `service.version` 等字段）。
3. **调阈值**：`tos.WithHighLatencyLogThreshold(n)`（单位 KB/s；`≤0` 关闭慢日志）。
4. **升级 SDK**：先看 CHANGELOG 是否改了默认阈值 / 日志格式。

运维侧本次**不改** Dockerfile / compose / 共享库。
