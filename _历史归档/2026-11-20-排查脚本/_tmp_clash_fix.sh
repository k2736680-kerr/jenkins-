#!/bin/bash
CFG="$HOME/Library/Application Support/io.github.clash-verge-rev.clash-verge-rev/clash-verge.yaml"

echo "===== 1. 备份 ====="
cp "$CFG" "$CFG.bak-$(date +%Y%m%d%H%M%S)" && echo "已备份"
ls -la "$CFG".bak-* 2>/dev/null | tail -2

echo
echo "===== 2. 当前相关配置 ====="
grep -nE 'allow-lan|bind-address|mixed-port' "$CFG" | head -5

echo
echo "===== 3. 修改 allow-lan ====="
python3 << 'PY'
import pathlib, re
p = pathlib.Path.home() / "Library/Application Support/io.github.clash-verge-rev.clash-verge-rev/clash-verge.yaml"
t = p.read_text()
if re.search(r'^allow-lan:\s*false', t, re.M):
    t = re.sub(r'^allow-lan:\s*false', 'allow-lan: true', t, flags=re.M)
    print("allow-lan: false -> true")
elif re.search(r'^allow-lan:', t, re.M):
    print("allow-lan 已存在，值非 false")
else:
    t = t.replace('mixed-port:', 'allow-lan: true\nbind-address: "*"\nmixed-port:', 1)
    print("新增 allow-lan: true")
# 确保 bind-address 是 *，否则只绑 127.0.0.1 仍然连不进来
if re.search(r'^bind-address:', t, re.M):
    t = re.sub(r'^bind-address:.*$', 'bind-address: "*"', t, flags=re.M)
    print("bind-address -> *")
else:
    t = t.replace('allow-lan: true', 'allow-lan: true\nbind-address: "*"', 1)
    print("新增 bind-address: *")
p.write_text(t)
PY

echo
echo "===== 4. 修改后确认 ====="
grep -nE 'allow-lan|bind-address|mixed-port' "$CFG" | head -5
