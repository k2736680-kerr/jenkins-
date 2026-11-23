import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

REG = "moyoung-ap-southeast-1.cr.volces.com/service"

MAC_CMD = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
IMG=REGX/php-runtime:8.2-fpm-arm64

echo "=== 1. 直接用这个镜像跑 php-fpm 会怎样（关键）==="
timeout 15 $D run --rm IMG 2>&1 | tail -5
echo "rc=$?"

echo
echo "=== 2. 带命令跑 ==="
timeout 15 $D run --rm IMG php -v 2>&1 | tail -3

echo
echo "=== 3. 强行指定 entrypoint 再跑 fpm 命令 ==="
timeout 15 $D run --rm --entrypoint /usr/local/sbin/php-fpm IMG -F -R -t 2>&1 | tail -5

echo
echo "=== 4. 之前的构建日志还在吗（找 hang 的根因）==="
ls -la ~/php-runtime-test/ 2>&1 | head -10
if [ -f ~/php-runtime-test/build.log ]; then
  echo "--- build.log 最后 25 行 ---"
  tail -25 ~/php-runtime-test/build.log
fi

echo
echo "=== 5. 其它构建日志 ==="
ls -la ~/php-runtime/ 2>&1 | head -15
for f in ~/php-runtime/*.log ~/php-runtime-test/*.log; do
  [ -f "$f" ] && echo "## $f ($(wc -l < "$f") 行)" && tail -6 "$f"
done

echo
echo "=== 6. colima 内 DNS / registry 连通 ==="
$D manifest inspect IMG 2>&1 | head -5
echo "--- VM 内 DNS ---"
$D run --rm --network host alpine:3.20 sh -c 'nslookup moyoung-ap-southeast-1.cr.volces.com 2>&1 | head -6; wget -O- -T 8 https://moyoung-ap-southeast-1.cr.volces.com/v2/ 2>&1 | head -2' 2>&1 | tail -10

echo
echo "=== 7. 镜像有哪些 layer 大（看体积构成）==="
$D history IMG --format '{{.Size}}\t{{.CreatedBy}}' 2>&1 | head -8

echo
echo "=== 8. php-build 容器里能补 nginx 吗 ==="
$D ps -a --format '{{.Names}} {{.Status}}' | grep php-build
'''

C155_CMD = r'''
echo "=== 仓库里的 tags（有 amd64 层吗）==="
timeout 30 docker manifest inspect REGX/php-runtime:8.2-fpm-arm64 2>&1 | head -25
echo
echo "--- 试 8.2-v1 / 8.2-v1-amd64 / 8.2-fpm-amd64 ---"
for t in 8.2-v1 8.2-v1-amd64 8.2-v1-arm64 8.2-fpm 8.2-fpm-amd64 8.2-fpm-arm64; do
  printf '%-20s ' "$t"
  timeout 20 docker manifest inspect REGX/php-runtime:$t >/dev/null 2>&1 && echo EXISTS || echo MISSING
done
echo
echo "=== vega-server 仓库 tags 前 8 ==="
timeout 20 curl -s -u "$(python3 -c 'import json;d=json.load(open("/home/kerr/.docker/config.json"));print(d["auths"]["moyoung-ap-southeast-1.cr.volces.com"]["auth"])' 2>/dev/null)" \
  "https://moyoung-ap-southeast-1.cr.volces.com/v2/service/vega-server/tags/list?n=8" 2>&1 | head -5
'''

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def probe(title, host, user, pw, cmd, t=240):
    print('#' * 70); print(f'# {title}  ({host})'); print('#' * 70)
    try:
        c = mk(host, user, pw)
        _, out, err = c.exec_command(cmd.replace('REGX', REG), timeout=t)
        print(out.read().decode('utf-8', 'replace'))
        e = err.read().decode('utf-8', 'replace')
        if e.strip(): print('[stderr]', e[:600])
        c.close()
    except Exception as ex:
        print('FAIL:', type(ex).__name__, ex)
    print()

threads = [
    threading.Thread(target=probe, args=('mac-arm64', '10.0.33.68', 'admin', '5555', MAC_CMD, 300)),
    threading.Thread(target=probe, args=('155 主控（查仓库 tags）', '10.0.30.155', 'kerr', 'hdfs@100.com', C155_CMD, 180)),
]
for t in threads: t.start()
for t in threads: t.join()
