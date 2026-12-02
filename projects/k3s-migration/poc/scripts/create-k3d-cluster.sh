#!/usr/bin/env bash
# 在已有 Docker 的机器上创建可销毁的 k3d 多节点集群（ADQ-656 PoC）
# 不替代宿主机上现有 Compose；仅用于调研验证。
set -euo pipefail
CLUSTER="${CLUSTER:-adq656-poc}"
HOST_PORT="${HOST_PORT:-18110}"

if ! command -v k3d >/dev/null; then
  echo "k3d not found; install to ~/bin first" >&2
  exit 1
fi
if ! command -v kubectl >/dev/null; then
  echo "kubectl not found" >&2
  exit 1
fi

k3d cluster delete "$CLUSTER" 2>/dev/null || true
k3d cluster create "$CLUSTER" \
  --servers 1 \
  --agents 2 \
  --port "${HOST_PORT}:80@loadbalancer" \
  --k3s-arg "--disable=metrics-server@server:0" \
  --wait

export KUBECONFIG
KUBECONFIG="$(k3d kubeconfig write "$CLUSTER")"
echo "KUBECONFIG=$KUBECONFIG"
echo "POC_HTTP_PORT=$HOST_PORT" > "${HOME}/adq656-poc.env"
kubectl get nodes -o wide
