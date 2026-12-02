# ADQ-656 PoC（Compose → K3s）

可销毁的多节点 K3s（k3d）验证：跨节点调度、Traefik Ingress、滚动更新、回滚、节点故障时服务可用性。

## 目录

```text
manifests/     raw YAML（主验证路径）
helm/adq656-demo/  等价 Helm chart
scripts/       create-k3d-cluster.sh / run-poc.sh
RESULTS.txt    一次实测摘录（155）
```

## 在 155 上复现（已跑通）

前置：Docker；`k3d`/`kubectl` 可放在 `~/bin`（无需 sudo 装系统包）。

```bash
export PATH="$HOME/bin:$PATH"
# 宿主 18081 可能被占，默认用 18110
HOST_PORT=18110 ./scripts/create-k3d-cluster.sh
HOST_PORT=18110 ./scripts/run-poc.sh
```

访问：`curl -H 'Host: demo-api.poc.local' http://127.0.0.1:18110/`

清理：`k3d cluster delete adq656-poc`

## 未覆盖

- 裸机安装 K3s（214 / worker）
- Tailscale 组网与 MTU
- 真实业务镜像与 Jenkins helm 部署改造
