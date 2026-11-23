import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

NODES_CMD = r'''
echo "=== Jenkins 节点清单 ==="
sudo -n true 2>/dev/null && SUDO=sudo || SUDO=
$SUDO ls /var/lib/docker/volumes 2>/dev/null | head -5
docker exec jenkins sh -c 'ls /var/jenkins_home/nodes/ 2>/dev/null || echo NO_NODES_DIR' 2>&1
echo
echo "--- 每个节点：名称 / 标签 / 远程目录 ---"
docker exec jenkins sh -c '
for d in /var/jenkins_home/nodes/*/; do
  [ -d "$d" ] || continue
  n=$(basename "$d")
  echo "## $n"
  grep -o "<label>[^<]*</label>" "$d/config.xml" 2>/dev/null | head -1
  grep -o "<remoteFS>[^<]*</remoteFS>" "$d/config.xml" 2>/dev/null | head -1
  grep -o "<numExecutors>[^<]*</numExecutors>" "$d/config.xml" 2>/dev/null | head -1
done' 2>&1

echo
echo "=== 控制器本机 docker 负载 ==="
docker ps --format '{{.Names}}' | head -10
uptime
nproc
free -g | head -2
'''

MAC_NET_CMD = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
echo "=== 1. 直连（不走代理）测速 ==="
for u in https://mirrors.aliyun.com/debian/dists/trixie/Release https://pecl.php.net/get/redis https://getcomposer.org/installer; do
  printf '%-55s ' "$u"
  curl -s -o /dev/null --noproxy '*' -m 12 -w "code=%{http_code} time=%{time_total}s\n" "$u" 2>&1 || echo FAIL
done

echo
echo "=== 2. 走代理测速 ==="
for u in https://mirrors.aliyun.com/debian/dists/trixie/Release https://pecl.php.net/get/redis; do
  printf '%-55s ' "$u"
  curl -s -o /dev/null -x http://10.0.30.155:17887 -m 12 -w "code=%{http_code} time=%{time_total}s\n" "$u" 2>&1 || echo FAIL
done

echo
echo "=== 3. 当前构建进度 ==="
tail -3 ~/php-runtime-test/build.log
grep -c '^#5 ' ~/php-runtime-test/build.log || true
date '+now=%H:%M:%S'
'''

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def probe(title, host, user, pw, cmd, t=120):
    print('#' * 70); print(f'# {title}  ({host})'); print('#' * 70)
    try:
        c = mk(host, user, pw)
        _, out, err = c.exec_command(cmd, timeout=t)
        print(out.read().decode('utf-8', 'replace'))
        e = err.read().decode('utf-8', 'replace')
        if e.strip(): print('[stderr]', e[:500])
        c.close()
    except Exception as ex:
        print('FAIL:', type(ex).__name__, ex)
    print()

threads = [
    threading.Thread(target=probe, args=('155 节点清单', '10.0.30.155', 'kerr', 'hdfs@100.com', NODES_CMD, 120)),
    threading.Thread(target=probe, args=('mac 网络/进度', '10.0.33.68', 'admin', '5555', MAC_NET_CMD, 120)),
]
for t in threads: t.start()
for t in threads: t.join()