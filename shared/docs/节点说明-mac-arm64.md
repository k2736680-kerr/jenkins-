# mac-arm64 节点接入说明

> 更新日期：2026-11-18
> 用途：给后续 Agent / 同事接手这台 macOS 构建节点用。**以机器实查为准**，与本文冲突时先看机器。

---

## 0. 一句话现状

> **2026-11-21 现状：节点在线，但拉不了广州仓库**（DNS 被 Clash 解析成 fake-ip `198.18.*`）。所以 arm64 基础镜像暂时不在这台打，见 `projects/vega-server/发布方案.md` §4。修好 DNS 后，流水线里 `RUNTIME_ARM64_NODE` 选 `mac-arm64` 即可。

`10.0.33.68`（Apple M4 Mac mini，macOS 26.5，arm64）已作为 Jenkins 节点 **`mac-arm64`** 接入，标签 `mac-arm64 mac arm64 darwin ios`，2 个执行器。
冒烟任务 `mac-arm64-smoke` **#2 / #3 / #4 SUCCESS**（#4 是**整机重启、无人登录桌面**之后跑的）。
Docker 走 **colima 无头 VM**（不依赖 Docker Desktop / GUI 登录）。

---

## 1. 机器与环境

| 项 | 值 |
|---|---|
| 主机名 | `tomludeMac-mini.local` / 短名 `tomludeMac-mini` |
| IP | `10.0.33.68`（en1 / Wi-Fi，掩码 `255.255.252.0`，网关 `10.0.32.1`） |
| 硬件 | Apple M4，10 核，24 GB 内存，926 GB 盘 |
| 系统 | macOS 26.5.1（Darwin 25.5.0） |
| 登录账号 | `admin`（**有 sudo**），密码在 `secrets/servers.env`，不写进文档 |
| SSH | 22 端口；`~/.ssh/authorized_keys` 已有 GHA runner / device-farm 等公钥 |
| Java | Temurin **26.0.2**（arm64）`/Library/Java/JavaVirtualMachines/temurin-26.jdk`；另有 brew `openjdk@17`（**agent 禁用 17**，见坑 2） |
| Xcode | 26.3；模拟器 runtime 15.0（不可用）/ 18.6 / 26.3 |
| Docker | **colima 0.10.3**（VM: vz / aarch64 / 4 CPU / 6 GiB / 60 GiB），引擎 **29.5.2 aarch64** |
| Docker CLI | `/opt/homebrew/bin/docker` 29.9.3（brew formula，**优先**）；`/usr/local/bin/docker` 是 Docker Desktop 的 |
| FileVault | **已开启** → 无法配置开机自动登录 |

已有其它常驻任务（**勿误杀**）：GitHub Actions runner `actions.runner.Ad-Quanta.mac`、device-farm 若干 `com.alcor.*`、MySQL / Redis、Clash Verge。

---

## 2. Jenkins 侧配置

| 项 | 值 |
|---|---|
| 节点名 | `mac-arm64` |
| 描述 | Apple M4 Mac mini arm64 (10.0.33.68) - iOS/arm64 builds |
| 标签 | `mac-arm64 mac arm64 darwin ios` |
| 执行器 | 2 |
| 远程根目录 | `/Users/admin/jenkins-agent/work` |
| 启动方式 | **JNLP + WebSocket**（`JNLPLauncher(webSocket=true)`），非 SSH 插件 |
| 控制器 | `http://10.0.30.155:39322/` |
| secret | Mac 上 `~/jenkins-agent/secret`（600）；控制器侧 Groovy `getJnlpMac()` 可查 |
| 冒烟任务 | `mac-arm64-smoke`（Freestyle，绑定该节点） |

流水线用 `agent { label 'mac-arm64' }`（或 `'arm64'` / `'ios'`）命中。

---

## 3. Mac 上的文件与守护进程

| 路径 | 作用 |
|---|---|
| `/Users/admin/jenkins-agent/agent.jar` | remoting agent（源自控制器 `/jnlpJars/agent.jar`） |
| `/Users/admin/jenkins-agent/secret` | 节点 secret，600 |
| `/Users/admin/jenkins-agent/run-agent.sh` | 启动脚本，700（先补路由，再连控制器） |
| `/Users/admin/jenkins-agent/work` | remoteFS / 工作区 |
| `/Users/admin/jenkins-agent/launchd.out.log` / `.err.log` | agent 日志 |
| `/Users/admin/jenkins-agent/colima.log` / `colima-boot.log` | colima 启动日志 |
| `/usr/local/bin/jenkins-intranet-route.sh` | 内网路由修复脚本（root:wheel 755） |
| `/var/log/jenkins-intranet-route.log` | 路由守护日志 |

**三个系统级 LaunchDaemon**（都是 system 域，`launchctl list` 看不到，要用 `sudo launchctl print`）：

| Label | 作用 | 触发 |
|---|---|---|
| `com.moyoung.jenkins.mac-arm64` | Jenkins agent | `RunAtLoad` + `KeepAlive`，`UserName=admin`，注入 `DOCKER_HOST` |
| `com.moyoung.jenkins.intranet-route` | 补 `10.0.0.0/8` 路由 | `RunAtLoad` + `StartInterval=60` |
| `com.moyoung.jenkins.colima` | 起 colima VM + docker | `RunAtLoad`（一次性，非常驻） |

常用命令：

```bash
sudo launchctl print system/com.moyoung.jenkins.mac-arm64 | head -20
sudo launchctl kickstart -k system/com.moyoung.jenkins.mac-arm64     # 重启 agent
sudo launchctl kickstart -k system/com.moyoung.jenkins.intranet-route
sudo launchctl kickstart -k system/com.moyoung.jenkins.colima
tail -f /Users/admin/jenkins-agent/launchd.err.log
/opt/homebrew/bin/colima list / colima status
```

卸载：

```bash
sudo launchctl bootout system/com.moyoung.jenkins.mac-arm64
sudo launchctl bootout system/com.moyoung.jenkins.intranet-route
sudo launchctl bootout system/com.moyoung.jenkins.colima
sudo rm -f /Library/LaunchDaemons/com.moyoung.jenkins.{mac-arm64,intranet-route,colima}.plist \
           /usr/local/bin/jenkins-intranet-route.sh
```

---

## 4. 坑（按重要性）

### 坑 1（最关键）：Clash Verge 的 TUN 抢占内网路由

Clash Verge 开 TUN（`utun1024`，fake-ip `198.18.0.0/16`，`auto-route: true`），把默认路由和 `1/8`~`128/1` 都牵到 TUN。**`10.0.0.0/8` 没有路由**，表现为：

```text
nc 10.0.30.155 39322  → Network is unreachable
curl http://10.0.30.155:39322/ → 000
```

但同网段 `10.0.32.0/22`（直连）是通的，所以 `10.0.33.68` 自己上网正常（走 Clash 代理）。TUN 配置里虽有 `route-exclude-address: 10.0.0.0/8`，**实测没生效**。

修复就一条：

```bash
sudo route -n add -net 10.0.0.0/8 10.0.32.1
```

加完之后 `10.0.30.155` / `10.0.30.50` / `10.0.80.214:8180` 全通。（`10.0.10.5:19999` 是 `Connection refused`，那是对方端口没开，不是路由问题。）

`jenkins-intranet-route.sh` 每 60 秒检查：缺了就 `add`，被 Clash 改到 `198.18.*` 就 `change` 回来。**网关动态读取**（`netstat` 取 default 网关并排除 `198.18.*`），换网络不用改脚本。

> 副作用：`10/8` 走内网后，**被 Clash 代理的 `10.x` 资源会失效**。当前这台没有这种需求。
> 长期解法是在 Clash Verge 里真正生效 `route-exclude-address: 10.0.0.0/8`，然后撤掉这个补丁守护。

### 坑 2：JDK 17 跑不了 agent

控制器 Jenkins **2.580.2**，remoting `3386.v353e57a_1b_ea_0` 用 **Java 21+** 编译。用 brew `openjdk@17` 启动会连上后立刻炸：

```text
java.lang.UnsupportedClassVersionError: Failed to load hudson.slaves.SlaveComputer$SlaveVersion
Terminated / Read side closed
```

必须用 **Temurin 26**，`run-agent.sh` 里已写死。

### 坑 3：Docker Desktop 不能无头自启 → 改用 colima

Docker Desktop 需要**有人登录桌面会话**才能跑；这台 FileVault 已开，又不能配自动登录。重启后 `docker=DOWN`、`docker desktop start` 报 `Domain does not support specified action`。

解决：装 **colima**（无头 VM），Docker Desktop 的 `AutoStart` 置 `false` 避免抢 context。

colima 首次启动时 provisioning 会卡在 VM 内 DNS：

```text
sudo: unable to resolve host lima-colima: Temporary failure in name resolution
```

导致 docker 服务 `inactive`、`colima status` 报 `error retrieving current runtime: empty value`。修复（已做，但 **VM 重建后要再做一次**）：

```bash
colima ssh -- sh -c 'grep -q lima-colima /etc/hosts || echo "127.0.0.1 lima-colima" | sudo tee -a /etc/hosts'
colima ssh -- sudo systemctl start docker
```

改完后 `colima list` 的 `RUNTIME` 列才会出现 `docker`。

**agent 怎么找到 docker**：`com.moyoung.jenkins.mac-arm64.plist` 里写死了

```xml
<key>DOCKER_HOST</key>
<string>unix:///Users/admin/.colima/default/docker.sock</string>
```

流水线里直接 `docker ...` 即走 colima，无需 `colima start`（守护已拉起来）。

已验证：`docker pull --platform linux/arm64 alpine:3.20` / `busybox:1.36` 成功；`--platform linux/amd64` 也能跑（QEMU，输出 `x86_64`）。**这台跑 `linux/arm64` 是原生**，正好补 155 只能 QEMU 模拟 arm64 的短板。

### 坑 4：secret 别走命令行参数

`-secret <hex>` 会出现在 `ps` 里。`run-agent.sh` 用 **`-secret @/Users/admin/jenkins-agent/secret`**（文件形式），已验证可用。

### 坑 5：agent 必须是 system LaunchDaemon

一开始装 `~/Library/LaunchAgents`（gui 域），**要求有人登录桌面**。改到 `/Library/LaunchDaemons`（system 域 + `UserName=admin`）后开机即起，不依赖 GUI。代价：`launchctl list` 看不到，得用 `sudo launchctl print system/...`。

改 plist 后要 **bootout + bootstrap**（`kickstart` 只重启进程、不重读 plist）：

```bash
sudo launchctl bootout system/com.moyoung.jenkins.mac-arm64
sudo launchctl bootstrap system /Library/LaunchDaemons/com.moyoung.jenkins.mac-arm64.plist
```

---

## 5. 已验证项

| 项 | 结果 |
|---|---|
| 控制器 → Mac 22 | 通 |
| Mac → 控制器 39322 / 53420 | 通（加 `10/8` 后） |
| 节点上线 | `online=true`，标签正确 |
| 冒烟构建 | **#2 / #3 / #4 SUCCESS** |
| 构建内实测 | arm64 / macOS 26.5.1 / 10 核 / 24 GB / Java 26 / Docker 29.5.2 arm64 / Xcode 26.3 / `controller_http=200` / arm64 容器 → `aarch64` |
| 路由自愈 | 删掉 `10/8` 后脚本跑一次即恢复 |
| agent 自愈 | `kill -9` 后 launchd 自动拉起并重连 |
| Docker 拉取 | arm64 与 amd64 均通过 |

---

## 6. 重启验证（2026-11-18 实测，两轮）

**第 1 轮（19:03）**：此时还是 Docker Desktop + 旧配置。结果：路由 45 秒自愈、agent 自动重连、节点上线；但 **Docker 没起来**（GUI 会话缺失）。→ 因此引入 colima。

**第 2 轮（19:26，最终配置）**：`sudo shutdown -r now`，全程**无人登录桌面**（`stat -f '%Su' /dev/console` = `root`）。

| 检查项 | 结果 |
|---|---|
| sshd 恢复 | 约 150 秒 |
| `10/8` 路由 | **约 45 秒自动补上**（`10.0.32.1`） |
| 控制器连通 | `ctrl=200` |
| colima / Docker | **自动 Running，29.5.2 aarch64** |
| agent 进程 | 自动起来（admin） |
| Jenkins 节点 | **`online=true`** |
| 重启后构建 | **`mac-arm64-smoke` #4 SUCCESS** |

**结论：断电/重启后无需人工干预，约 2~3 分钟后节点自动可用。**

---

## 7. 已知限制

1. **FileVault 开着** → 开机需人工解锁磁盘（或已有多日的正常运行时间时不受影响）。若哪天要真正“无人值守冷启动”，需评估关闭 FileVault 或用 `fdesetup authrestart`。
2. **colima VM 重建后**要重做「坑 3」的 hosts + `systemctl start docker`。
3. Clash Verge 若升级/改配置，可能再次抢占路由（守护会兜住，但根因还在）。
4. iPhone 真机未接（`system_profiler SPUSBDataType` 无设备，`idevicepair`/`iproxy` 未装）；**iOS 构建目前只能跑模拟器**。

---

## 8. 后续可做

1. 写指向 `mac-arm64` 的 iOS 流水线（Xcode 26.3 + 模拟器已就绪）。
2. 这台作 **arm64 镜像原生构建机**（`docker buildx --platform linux/arm64`，无 QEMU 开销）。
3. Clash 侧真正排除 `10/8` 后，撤掉 `jenkins-intranet-route` 守护。
4. 需要真机测试时再装 `libimobiledevice` + 接设备。