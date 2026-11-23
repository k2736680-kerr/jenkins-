#!/bin/bash
echo "=== 1. deploy 用户与组 ==="
id
echo
echo "=== 2. 非特权 user namespace（rootless 必需）==="
cat /proc/sys/user/max_user_namespaces 2>/dev/null
cat /proc/sys/kernel/unprivileged_userns_clone 2>/dev/null || echo "(no unprivileged_userns_clone knob)"
echo
echo "=== 3. subuid / subgid（rootless 必需）==="
grep '^deploy:' /etc/subuid /etc/subgid 2>/dev/null || echo "NO_SUBUID_SUBGID"
echo
echo "=== 4. rootless 依赖工具 ==="
for c in newuidmap newgidmap slirp4netns pasta fuse-overlayfs dockerd-rootless-setuptool.sh rootlesskit; do
  p=$(command -v $c 2>/dev/null)
  echo "$c=${p:-MISSING}"
done
echo
echo "=== 5. 已装的 docker 相关包 ==="
dpkg -l 2>/dev/null | awk '/docker|uidmap|rootless|slirp|fuse-overlay/ {print $2, $3}'
echo
echo "=== 6. XDG_RUNTIME_DIR 与 linger ==="
echo "XDG_RUNTIME_DIR=${XDG_RUNTIME_DIR:-unset}"
loginctl show-user deploy 2>/dev/null | grep -i linger || echo "linger info 不可读"
echo
echo "=== 7. 现有镜像（rootless 后需重新 load）==="
ls -lh /tmp/vega-*.tar.gz 2>/dev/null || echo NO_TAR
echo
echo "=== 8. 9509 服务仍在监听吗 ==="
ss -lnt 2>/dev/null | grep 9509 || echo NOT_LISTENING
