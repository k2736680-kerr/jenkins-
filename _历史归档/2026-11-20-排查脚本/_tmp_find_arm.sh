#!/bin/bash
echo "=== 1. 155 能免密到哪些机器 ==="
for h in 10.0.33.68 10.0.30.50 10.0.30.52 10.0.30.53 10.0.30.55; do
  r=$(timeout 6 ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o ConnectTimeout=5 "$h" 'uname -m' 2>/dev/null)
  [ -n "$r" ] && echo "$h -> 免密OK arch=$r" || echo "$h -> 不可达"
done

echo
echo "=== 2. Jenkins 节点配置里的 arm 节点 ==="
grep -rl 'mac-arm64\|10.0.33' /var/jenkins_home/nodes/ 2>/dev/null | head -5
ls /var/jenkins_home/nodes/ 2>/dev/null

echo
echo "=== 3. mac-arm64 节点配置 ==="
cat /var/jenkins_home/nodes/mac-arm64/config.xml 2>/dev/null | grep -E 'host|remoteFS|launcher|userName' | head -10
