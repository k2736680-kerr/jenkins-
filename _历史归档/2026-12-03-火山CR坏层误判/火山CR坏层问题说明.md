# 火山引擎容器镜像服务：应用仓坏层导致 push 失败

> **⚠️ 2026-12-03 14:50 复核：本文结论不成立，不要发工单。**
> - `go-runtime:alpine3.20-r4-amd64/-arm64` 的全部层（`25f1d6b1`、`42c787b5`、`e574a4ef` / `0289bef0`、`3f26bc2d`、`42c787b5`）在 `go-runtime` 和 `sirius-proxy` 仓都能读到（HEAD 200）。
> - `48eff197`、`aed1d978` **不是 go-runtime 的层**，是 worker 本地构建出的 sirius-proxy 应用层；仓库里没有任何标签引用它们（逐个查了 sirius-proxy 全部 20 个标签）。
> - 仓库回 404 `BLOB_UNKNOWN` 是因为这个层从没上传成功，不是「仓里坏了」。push 在上传这一层时失败，真正原因待查（见 `所有项目通用规则.md` 待办）。
>
> 以下为原稿，保留作记录。
>
> 给火山工单用。现象在 `sirius-proxy` 复现；同区同产品的其他 Go 应用仓也可能中招。  
> 日期：2026-12-03 · 区域：广州 · 实例：`moyoung-cn-guangzhou.cr.volces.com`

## 仓库

| 角色 | 仓库 |
|------|------|
| 基础运行时（正常） | `moyoung-cn-guangzhou.cr.volces.com/service/go-runtime` |
| 应用仓（有坏层） | `moyoung-cn-guangzhou.cr.volces.com/service/sirius-proxy` |

## 坏层 digest

在 `sirius-proxy` 仓内，下列 blob 对 `docker pull` / push 校验报 **not found**（manifest 仍引用它们）：

| arch | blob digest |
|------|-------------|
| amd64 | `sha256:48eff197dffde0e869f8939b986d47cd68c114d52a153ac5107873f5491b0ec9` |
| arm64 | `sha256:aed1d9785753cff26d25a4931b6d5fc445dc13a5034c23a176c79985a4602064` |

## 复现步骤

1. 在 build 节点登录同一火山实例。
2. `docker pull moyoung-cn-guangzhou.cr.volces.com/service/go-runtime:<对应 arch 标签>`（成功）。
3. 将 runtime **原样** `docker tag` 为应用仓标签，例如：  
   `…/service/sirius-proxy:ci-runtime-seed-amd64`，再 `docker push`。  
   日志常见：`Mounted from service/go-runtime`（跨仓 mount，未真正上传层）。
4. 用该 seed 作 `FROM` 构建应用镜像并 `docker push …/sirius-proxy:<sha7>-amd64`（或 arm64）。
5. push 失败：registry 报应用仓内上述 blob **not found**。  
   即：manifest / mount 指向的层在应用仓侧不可读，跨仓 mount 把「幽灵引用」带进了应用仓。

对比：对 runtime 做 `docker export | docker import` 生成**新层 digest** 后再 push 到应用仓，同流程可成功（层被真正上传）。

## 报错原文（节选）

```text
error from registry: blob sha256:48eff197dffde0e869f8939b986d47cd68c114d52a153ac5107873f5491b0ec9 not found
```

```text
error from registry: blob sha256:aed1d9785753cff26d25a4931b6d5fc445dc13a5034c23a176c79985a4602064 not found
```

push 过程中还可见：

```text
48eff197dffd: Waiting
…
aed1d9785753: Waiting
```

## 期望

1. 查清 `sirius-proxy`（及同类应用仓）中上述 blob 为何进入 manifest / mount 图却不可拉取。  
2. 修复或清理坏层，并说明跨仓 `Mounted from` 在目标仓层缺失时的预期行为。  
3. 确认后续 `docker tag` + `docker push` 同仓种层不再挂到不可读 blob。

## 我方临时规避

CI 对 Go 应用：`export|import` 重写 runtime 层 digest 后再推应用仓 seed（见共享库 `goImageBuild`），不再依赖跨仓 mount。
