#!/bin/bash
set -e
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-b46
echo "=== 1. 这个镜像在哪台构建机上 ==="
for h in 10.0.30.50 10.0.30.52 10.0.30.53 10.0.30.55; do
  r=$(ssh -o BatchMode=yes -o ConnectTimeout=6 hadoop@$h "docker images $IMG --format '{{.ID}}' 2>/dev/null" 2>/dev/null)
  [ -n "$r" ] && echo "$h HAS_IMAGE $r"
done
