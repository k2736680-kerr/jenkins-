#!/usr/bin/env bash
# ADQ-656 PoC：在已有 kubeconfig 的环境部署并演示滚动更新 / 回滚。
# 默认假设集群已由 scripts/create-k3d-cluster.sh 创建。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NS="${NS:-adq656-poc}"
HOST_PORT="${HOST_PORT:-18110}"
INGRESS_HOST="${INGRESS_HOST:-demo-api.poc.local}"

kubectl apply -f "$ROOT/manifests/00-namespace.yaml"
kubectl apply -f "$ROOT/manifests/10-deployment.yaml"
kubectl rollout status "deploy/demo-api" -n "$NS" --timeout=120s
kubectl get pods -n "$NS" -o wide

echo "== Ingress check =="
curl -fsS -H "Host: ${INGRESS_HOST}" "http://127.0.0.1:${HOST_PORT}/" | tee /tmp/adq656-v1.html
grep -q 'version=v1' /tmp/adq656-v1.html

echo "== Rolling update to v2 =="
kubectl apply -f "$ROOT/manifests/20-rollout-v2.yaml"
kubectl rollout status "deploy/demo-api" -n "$NS" --timeout=120s
curl -fsS -H "Host: ${INGRESS_HOST}" "http://127.0.0.1:${HOST_PORT}/" | tee /tmp/adq656-v2.html
grep -q 'version=v2' /tmp/adq656-v2.html

echo "== Rollback (Deployment revision) =="
kubectl rollout undo "deploy/demo-api" -n "$NS"
kubectl rollout status "deploy/demo-api" -n "$NS" --timeout=120s
# 页面内容来自 ConfigMap；完整内容回滚需同时恢复 v1 ConfigMap
kubectl apply -f "$ROOT/manifests/10-deployment.yaml"
kubectl rollout status "deploy/demo-api" -n "$NS" --timeout=120s
curl -fsS -H "Host: ${INGRESS_HOST}" "http://127.0.0.1:${HOST_PORT}/" | tee /tmp/adq656-rollback.html
grep -q 'version=v1' /tmp/adq656-rollback.html

echo "PoC script finished OK"
