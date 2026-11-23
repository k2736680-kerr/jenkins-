#!/bin/bash
echo "=== 1. 常见 docker 路径 ==="
for p in /usr/local/bin/docker /opt/homebrew/bin/docker /Applications/Docker.app/Contents/Resources/bin/docker \
         ~/.docker/bin/docker /usr/local/bin/docker-compose; do
  [ -e "$p" ] && echo "EXISTS $p" || echo "missing $p"
done
echo
echo "=== 2. 搜一遍 ==="
ls -l /Applications/Docker.app/Contents/Resources/bin/ 2>/dev/null | head -8
echo "--- homebrew ---"
ls -l /opt/homebrew/bin/docker* 2>/dev/null | head -5
echo
echo "=== 3. PATH ==="
echo "$PATH"
echo
echo "=== 4. 是否有 colima / orbstack / podman ==="
for c in colima orbstack podman lima limactl; do
  command -v $c >/dev/null 2>&1 && echo "FOUND $c -> $(command -v $c)" || echo "no $c"
done
ls -d /Applications/OrbStack.app /Applications/Docker.app /Applications/Podman*.app 2>/dev/null
echo
echo "=== 5. Jenkins agent 进程的 PATH（如果有）==="
ps aux | grep -iE 'jenkins|agent.jar|remoting' | grep -v grep | head -3
echo
echo "=== 6. 是否有 socket ==="
ls -l /var/run/docker.sock ~/.docker/run/docker.sock ~/.colima/default/docker.sock 2>/dev/null
