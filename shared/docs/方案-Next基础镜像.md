# Next.js 基础镜像（node-build / node-runtime）

> 2026-12-07。对照 Go 的 `go-build` / `go-runtime`、PHP 的 `php-runtime`。
> 文件：`shared/node-base/`。线上共享库**不用改行为**：`deploy.buildArgs` 和 `ARG NODE_IMAGE` 已经在 `nextjsImageBuild` / `nextjsCdPipeline` 里。
> **还没把这些镜像推进火山仓**，也还没改 `mario-moyoung/moy-requestly` 的 Dockerfile。默认继续用公共 `node:26-bookworm`，现有构建不会坏。

## 1. 现在慢在哪

moy-requestly（`main` `820d053`，worker-03 工作区读到的 Dockerfile）每次都是：

| 阶段 | 基座 | 每次构建在做什么 |
|---|---|---|
| `build`（`--platform=$BUILDPLATFORM`，worker 上是 amd64） | `node:26-bookworm` | apt（python3/make/g++）+ `npm ci` + `npm run build` |
| `native`（目标架构；正式是 arm64，x86 上走 qemu） | 同上 | 再 apt + `npm ci --ignore-scripts` + `npm rebuild better-sqlite3 sharp @prisma/engines` |
| 运行 | `node:26-bookworm-slim` | 拷整个 `/app`，再用 native 的 `node_modules` 盖掉 |

`next build` 放在构建机架构上，是为了躲开 qemu 里 `prisma generate` 崩（Dockerfile 自己的注释）。正式 arm64 的成本在 `native`，不在 `next build`。

层缓存只能命中**这台** worker。任务会落到 02/03/04/05 任意一台，冷机器就重做 apt 和 npm ci。`buildx --pull` 再碰上浮动标签 `node:26-bookworm`，基座一变，后面的层全废。

## 2. 省不掉的那一步

**源码变了就不能省 `npm run build`。** 这就是 Go 的编译。  
「只 copy 代码」指的是：**工具链和依赖提前烤进基础镜像**；每天的构建变成拉基座、拷源码、跑 `next build`、组装运行层。  
除非另做「CI 里先 `next build`，镜像只打包现成的 `.next`」，否则编译还在。本文不走那条路（现有流水线的镜像构建和 CI 是分开的，CI 不跑 `next build`）。

| 烤进基础镜像之后 | 每天源码变、lock 不变 | lock 或 Node 大版本变了 |
|---|---|---|
| 只烤 `node-build`（有编译器，没有 `node_modules`） | 不再 apt；**仍然 `npm ci`** | 重烤 `node-build` |
| 再烤 lockfile deps 镜像 | apt 和 `npm ci` 都不跑，只 `npm run build` | 重烤对应 deps 标签；`node-build` 不用动 |

所以要接近 Go/PHP 那种「每天主要是拷代码」，**deps 镜像得一起烤**。只烤 `node-build` 只去掉 apt。

## 3. 镜像名和仓库

都在广州 `moyoung-cn-guangzhou.cr.volces.com/service/`，和 `go-runtime`、`php-runtime` 同级。  
**只加新标签，不覆盖旧标签。** 要升级就换 `r1` → `r2`，不要推同一个 tag。

| 镜像 | 标签 | 里面有什么 | 什么时候重烤 |
|---|---|---|---|
| `node-build` | `26-bookworm-r1-amd64` / `-arm64` | `node:26-bookworm` + python3/make/g++ + npm 源 `registry.npmmirror.com`。**没有**业务 `node_modules` | Node 26 基座要换、编译包要改、npm 源要改。不是每个业务提交 |
| `node-runtime` | `26-bookworm-slim-r1-amd64` / `-arm64` | `node:26-bookworm-slim`。不装编译器，不设 `NODE_ENV` / `PORT` | 跟 Node 小版本基座一起换 |
| `<项目>-deps` | 见下 | 按 lockfile 装好的 `node_modules` | **lockfile 变了**，或 deps 的 `rN` 要换（`.npmrc`、native 包列表、换了 `node-build` 修订） |

deps 标签（moy-requestly 为例）：

```text
moy-requestly-deps:build-<lock12>-r1-amd64
moy-requestly-deps:native-<lock12>-r1-amd64
moy-requestly-deps:native-<lock12>-r1-arm64
```

- `<lock12>` = `sha256sum package-lock.json` 的前 12 位。2026-12-07 `main` `820d053` 上是 `71a56383e6cc`（全长写在镜像里的 `/etc/moyoung-lockfile.sha256`，用来核对，不靠这 12 位防冲突）。
- `build-…-amd64` **只有 amd64**。`next build` / `prisma generate` 固定在构建机架构（worker 都是 amd64），和现 Dockerfile 的 `--platform=$BUILDPLATFORM` 一样。
- `native-…` 两个架构都要。正式服 arm64 的 `better-sqlite3` / `sharp` / `@prisma/engines` 在这张镜像里已经编好，每天的正式构建只拉，不再 qemu 里 `npm ci`。

第一次推之前：若火山仓不会在 push 时自动建库，先在 `service` 下建 `node-build`、`node-runtime`、`<项目>-deps`。

## 4. 业务 Dockerfile 怎么接

样板：`shared/node-base/app.Dockerfile`（按 moy-requestly 现在的三阶段写的，拷进业务仓根目录 `Dockerfile`）。

```dockerfile
ARG NODE_IMAGE=node:26-bookworm
ARG NODE_RUNTIME_IMAGE=node:26-bookworm-slim
ARG TARGETARCH
ARG NODE_BUILD_IMAGE=${NODE_IMAGE}
ARG NODE_DEPS_BUILD_IMAGE=${NODE_BUILD_IMAGE}
ARG NODE_DEPS_NATIVE_IMAGE=${NODE_BUILD_IMAGE}
```

基础镜像推进仓之后，只改默认值（`${TARGETARCH}` 由 buildx 填）：

```dockerfile
ARG NODE_BUILD_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-${TARGETARCH}
ARG NODE_RUNTIME_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/node-runtime:26-bookworm-slim-r1-${TARGETARCH}
ARG NODE_DEPS_BUILD_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/moy-requestly-deps:build-71a56383e6cc-r1-amd64
ARG NODE_DEPS_NATIVE_IMAGE=moyoung-cn-guangzhou.cr.volces.com/service/moy-requestly-deps:native-71a56383e6cc-r1-${TARGETARCH}
```

`ARG NODE_IMAGE=` 必须是**不带** `${TARGETARCH}` 的具体名字。流水线用这一行选 CI 镜像（`nextjsCdPipeline` 原文匹配 `ARG NODE_IMAGE=`）。CI 只在 amd64 worker 上跑。基础镜像好了以后，任务里写 `image: '…/node-build:26-bookworm-r1-amd64'`，不要把带 `${TARGETARCH}` 的字符串塞给 CI。

行为：

- 基座里已经有 `g++` 就不再 `apt-get`（公共 node 没有，这一层仍会装，保证没烤镜像时也能建）。
- deps 镜像里的 `/etc/moyoung-lockfile.sha256` 和本次 `package-lock.json` 一致就不再 `npm ci`；不一致就退回 `npm ci`（lock 变了构建不会直接失败）。
- 然后照旧 `npm run build`（含 `prebuild` → `prisma generate`）。
- 运行层不再把 amd64 的 `node_modules` 打进去再盖掉：build 阶段最后删掉 `node_modules`，运行层只拷 native 那份。源码、`.next`、`src/generated` 仍从 build 阶段整份拷走（`next start` 还要读 `next.config.ts`、prisma client；不改成 `output: 'standalone'`，避免行为变了）。

## 5. Jenkins：`deploy.buildArgs` 不要钉架构

`nextjsImageSettings` 的 `deploy.buildArgs` 是**一份** Map，测试 amd64 和正式 arm64 共用。  
在任务里写 `NODE_BUILD_IMAGE=…-amd64` 会让正式构建也去拉 amd64。

| 参数 | 写在哪 |
|---|---|
| `NODE_BUILD_IMAGE` / `NODE_RUNTIME_IMAGE` / `NODE_DEPS_NATIVE_IMAGE` | 业务 Dockerfile 默认值，用 `${TARGETARCH}`。不要写进任务 |
| `NODE_DEPS_BUILD_IMAGE` | 也可以写进任务（永远 amd64）。lock 一变就要改任务，所以放 Dockerfile 默认值更合适 |
| `image:` | CI 专用，烤好之后写成 `node-build:26-bookworm-r1-amd64` |

只有「这次只打一个架构、临时换一张镜像」才在任务里盖 `buildArgs`。示例（**没有写进线上任务**）：

```groovy
// 不要和正式 arm64 一起用。
deploy: [
    buildArgs: [
        NODE_BUILD_IMAGE: 'moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-amd64',
    ],
]
```

换了基础镜像之后，同 commit 要重打应用镜像：构建参数 `FORCE_BUILD=true`。

## 6. worker 基线

`shared/jenkins-init/worker-baseline-check.sh` 增加 4 条：两个 `node-build`、两个 `node-runtime`。  
**r1 推进仓之前这 4 条 MISS 是预期**，不是 worker 坏了。deps 标签跟着 lockfile 走，不进基线；构建时 `--pull` 即可。

什么时候再跑检查：新 worker、这 4 个标签烤好或换成 `r2`、构建报拉不到镜像。4 台都要有，和 go/php 一样。

## 7. 构建和推送（Owner / 运维在 build worker 上跑）

脚本默认**只打印命令**。真正构建并推送要 `PUSH=1`，并且带上火山仓账号（Jenkins 凭据 `volcengine-registry`，不要写进仓库、不要写进本文）。

不要用 buildx 的 docker-container 驱动（会拉 `moby/buildkit`，worker 出不了 Docker Hub）。和 `go-base/build-base.sh` 一样：`docker pull --platform` 打成本地标签，再 `docker build --platform`。arm64 靠 worker 上已有的 `qemu-user-static`。

公共 node 经 DaoCloud 拉（worker 不能直连 Docker Hub；daemon 的 mirror 对经典构建不一定生效）：

```bash
# 在 worker 的工作区里，不要在 /tmp。先看命令：
bash shared/node-base/build-base.sh

# 确认标签无误后再推（密码用环境变量，不进仓库）：
PUSH=1 REGISTRY_USER='…' REGISTRY_PASSWORD='…' bash shared/node-base/build-base.sh
```

推上去的标签：

```text
moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-amd64
moyoung-cn-guangzhou.cr.volces.com/service/node-build:26-bookworm-r1-arm64
moyoung-cn-guangzhou.cr.volces.com/service/node-runtime:26-bookworm-slim-r1-amd64
moyoung-cn-guangzhou.cr.volces.com/service/node-runtime:26-bookworm-slim-r1-arm64
```

deps（业务仓根目录当 context，里面要有 `package.json`、`package-lock.json`、`.npmrc`）：

```bash
# 先打印标签和命令（lock12 从 package-lock.json 算）
CONTEXT=/path/to/moy-requestly APP=moy-requestly bash shared/node-base/build-deps.sh

PUSH=1 REGISTRY_USER='…' REGISTRY_PASSWORD='…' \
  CONTEXT=/path/to/moy-requestly APP=moy-requestly \
  bash shared/node-base/build-deps.sh
```

`node-build` 还没在仓库里时，deps 脚本会失败在 `docker pull`。先跑 `build-base.sh`。  
arm64 的 native deps 仍然慢，但**每个 lockfile 只烤一次**，不是每个提交一次。

烤完后：把 `app.Dockerfile` 里那 4 个默认值改成上面的标签，提交业务仓；4 台 worker 再跑基线检查，MISS 应该变 OK。同 commit 要吃到新基座就 `FORCE_BUILD=true`。

## 8. 这次没做

- 没有 `docker push` 这些镜像（脚本默认不推）。
- 没有改 `mario-moyoung/moy-requestly`。本机 GitHub 钥匙是 kerr 的，仓库是私有的，`gh` 没登录；kerr 的 Jenkins API 开不了脚本控制台，不能导出 `git-mario`。不拿 admin、不读磁盘上的凭据。
- 没有改线上任务，没有点「发布正式服」。
- 共享库快照没改。线上已经会把 `deploy.buildArgs` 传给 buildx，也会读 `ARG NODE_IMAGE=`。
