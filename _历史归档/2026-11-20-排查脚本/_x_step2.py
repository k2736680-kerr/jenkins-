import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=180):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8', 'replace'), err.read().decode('utf-8', 'replace')

LOCAL = r'D:\AutoTestTools\Projects\jenkins自动化\定稿\php-runtime.Dockerfile'
REG = 'moyoung-ap-southeast-1.cr.volces.com/service'

def amd64():
    print('#' * 70); print('# 155 — 重启 amd64 基础层构建（原脚本被 pkill 误杀）'); print('#' * 70)
    c = mk('10.0.30.155', 'kerr', 'hdfs@100.com')
    sftp = c.open_sftp()
    run(c, 'mkdir -p /data/build/php-runtime', 30)
    sftp.put(LOCAL, '/data/build/php-runtime/Dockerfile')
    sftp.close()
    o, e = run(c, r'''
cd /data/build/php-runtime || exit 1
md5sum Dockerfile
rm -f build.log
setsid nohup env DOCKER_BUILDKIT=1 docker build \
  --platform linux/amd64 \
  -t REGX/php-runtime:8.2-v1-amd64 \
  -f Dockerfile . > build.log 2>&1 < /dev/null &
echo "STARTED"
sleep 20
echo "--- 前 15 行 ---"
head -15 build.log 2>&1
echo "--- 进程 ---"
pgrep -f "8.2-v1-amd64" | head -3
''', 120)
    print(o.replace('REGX', REG))
    if e.strip(): print('[stderr]', e[:400])
    c.close(); print()

def macdns():
    print('#' * 70); print('# mac — 直连为何失败（DNS/路由）'); print('#' * 70)
    c = mk('10.0.33.68', 'admin', '5555')
    o, _ = run(c, r'''
echo "--- 1. DNS 配置 ---"
scutil --dns 2>/dev/null | grep 'nameserver\[' | head -5
echo "--- 2. 解析测试 ---"
for h in mirrors.aliyun.com pecl.php.net getcomposer.org; do
  printf '%-28s ' "$h"
  dscacheutil -q host -a name "$h" 2>/dev/null | grep ip_address | head -1 || echo "resolve-fail"
done
echo "--- 3. 直连 curl 详细错误 ---"
curl --noproxy '*' -m 8 -sv https://mirrors.aliyun.com/debian/dists/trixie/Release -o /dev/null 2>&1 | grep -E 'Trying|Connected|error|Could not|resolve' | head -5
echo "--- 4. 直连 IP（绕过 DNS）---"
IP=$(dscacheutil -q host -a name mirrors.aliyun.com 2>/dev/null | grep ip_address | head -1 | awk '{print $2}')
echo "aliyun_ip=$IP"
[ -n "$IP" ] && curl --noproxy '*' -m 8 -s -o /dev/null -w "by_ip=%{http_code}\n" --resolve "mirrors.aliyun.com:443:$IP" https://mirrors.aliyun.com/debian/dists/trixie/Release
echo "--- 5. 当前构建 ---"
date '+now=%H:%M:%S'; tail -2 ~/php-runtime-test/build.log
''', 90)
    print(o); c.close(); print()

t1 = threading.Thread(target=amd64); t2 = threading.Thread(target=macdns)
t1.start(); t2.start(); t1.join(); t2.join()
