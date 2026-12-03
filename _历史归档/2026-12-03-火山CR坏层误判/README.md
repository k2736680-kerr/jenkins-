# 2026-12-03：火山 CR「坏层」结论不成立

原稿把 `blob sha256:48eff197… not found` 说成应用仓坏层，并据此加了种层 / save|load。复核后：

- 该层是应用构建产生的 `WORKDIR /app`，不在 `go-runtime`
- docker 跨仓 mount `from=service/go-runtime` 借不到（202），偶发报 blob not found
- 共享库已改为 push 失败时 registry 补传，并去掉种层

详见现用 `shared/docs/所有项目通用规则.md`「blob not found 自动修复」。火山工单暂缓，等 mount/from 证据齐再开。
