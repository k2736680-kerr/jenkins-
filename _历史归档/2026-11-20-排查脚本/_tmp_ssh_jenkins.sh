#!/bin/bash
echo "=== 1. 从 jenkins 容器里试免密 ==="
for h in 10.0.33.68 10.0.33.68; do
  docker exec jenkins bash -lc "timeout 8 ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o ConnectTimeout=6 admin@$h 'uname -m' 2>&1 | tail -2"
done

echo
echo "=== 2. jenkins 容器里的 ssh key ==="
docker exec jenkins bash -lc 'ls -la /root/.ssh/ 2>/dev/null | head -8; echo "---"; cat /root/.ssh/config 2>/dev/null | head -20'

echo
echo "=== 3. Jenkins 节点列表（XML）==="
ls /var/jenkins_home/nodes/ 2>/dev/null || docker exec jenkins bash -lc 'ls /var/jenkins_home/nodes/ 2>/dev/null'

echo
echo "=== 4. mac 节点配置 ==="
docker exec jenkins bash -lc 'cat /var/jenkins_home/nodes/mac-arm64/config.xml 2>/dev/null | head -40'
