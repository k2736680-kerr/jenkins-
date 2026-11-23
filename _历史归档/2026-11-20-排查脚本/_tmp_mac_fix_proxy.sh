#!/bin/bash
SETTINGS="$HOME/Library/Group Containers/group.com.docker/settings-store.json"
BACKUP="$SETTINGS.bak-$(date +%Y%m%d%H%M%S)"

echo "===== 1. 备份 ====="
cp "$SETTINGS" "$BACKUP" && echo "备份到: $BACKUP"

echo
echo "===== 2. 当前代理相关配置 ====="
python3 -c "
import json
p='$SETTINGS'
d=json.load(open(p))
for k in sorted(d):
    if 'roxy' in k or 'DNS' in k or 'dns' in k:
        print(f'{k} = {d[k]}')
"

echo
echo "===== 3. 修改 ====="
python3 << 'PY'
import json, pathlib
p = pathlib.Path.home() / "Library/Group Containers/group.com.docker/settings-store.json"
d = json.loads(p.read_text())

# 代理指向本机 Clash 端口
d["OverrideProxyHTTP"] = "http://127.0.0.1:7897"
d["OverrideProxyHTTPS"] = "http://127.0.0.1:7897"
d["ProxyHTTPMode"] = "manual"
# 内网与本地不走代理
d["OverrideProxyExclude"] = "localhost,127.0.0.1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,*.moyoung.com,*.volces.com"

p.write_text(json.dumps(d, indent=2, ensure_ascii=False))
print("已写入新配置")

# 校验
d2 = json.loads(p.read_text())
for k in ["OverrideProxyHTTP", "OverrideProxyHTTPS", "ProxyHTTPMode", "OverrideProxyExclude"]:
    print(f"{k} = {d2.get(k)}")
PY
