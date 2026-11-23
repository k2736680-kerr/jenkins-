import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

MAC_CMD = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
echo "=== 1. 现在有构建在跑吗 ==="
pgrep -fl "docker build" || echo "NO_BUILD_RUNNING"
ps aux | grep -c "[d]ocker build"

echo
echo "=== 2. build.log 现状 ==="
ls -la ~/php-runtime-test/build.log
wc -l ~/php-runtime-test/build.log
echo "--- 最后 8 行 ---"
tail -8 ~/php-runtime-test/build.log
echo "--- 里面出现过 ERROR / error 吗 ---"
grep -nE "ERROR|error:|failed|Killed" ~/php-runtime-test/build.log | tail -10 || echo "无错误行"

echo
echo "=== 3. 现在时间与日志 mtime 差 ==="
date '+now=%H:%M:%S'
stat -f 'log_mtime=%Sm' -t '%H:%M:%S' ~/php-runtime-test/build.log

echo
echo "=== 4. buildkit builder 状态 ==="
$D buildx ls 2>&1 | head -6
echo "--- buildkit 容器 ---"
$D ps -a --format '{{.Names}} | {{.Status}}' | grep -i buildkit || echo NO_BUILDKIT_CONTAINER

echo
echo "=== 5. 镜像磁盘 ==="
$D system df 2>&1 | head -6

echo
echo "=== 6. 无 timeout 命令，用 gtimeout 或后台跑；先测镜像能否启动（3 秒后杀）==="
$D run -d --name xtest IMGX 2>&1 | tail -2
sleep 3
$D ps -a --filter name=xtest --format '{{.Names}} | {{.Status}} | {{.Image}}'
echo "--- 日志 ---"
$D logs xtest 2>&1 | tail -5
$D rm -f xtest >/dev/null 2>&1

echo
echo "=== 7. nginx 到底有没有 ==="
$D run --rm --entrypoint sh IMGX -c 'command -v nginx || echo NO_NGINX; ls /etc/nginx 2>&1 | head -3; ls /usr/sbin/nginx 2>&1' 2>&1 | tail -5
'''

C155_CMD = r'''
echo "=== 1. docker 根目录空间 ==="
docker info --format 'root={{.DockerRootDir}}' 2>&1
df -h "$(docker info --format '{{.DockerRootDir}}' 2>/dev/null || echo /var/lib/docker)" 2>&1 | tail -2

echo
echo "=== 2. pecl / pecl.php.net 可达性（arm64 构建挂在这）==="
timeout 15 curl -s -o /dev/null -w "pecl=%{http_code}\n" https://pecl.php.net/get/redis 2>&1
timeout 15 curl -s -o /dev/null -w "github=%{http_code}\n" https://github.com 2>&1
timeout 20 curl -s -o /dev/null -w "aliyun-debian=%{http_code}\n" http://mirrors.aliyun.com/debian/dists/trixie/Release 2>&1

echo
echo "=== 3. 走代理时 ==="
timeout 15 env https_proxy=http://127.0.0.1:17887 curl -s -o /dev/null -w "pecl_via_proxy=%{http_code}\n" https://pecl.php.net/get/redis 2>&1

echo
echo "=== 4. 155 上 docker 能直接出网 build 吗（pull 已验证 OK）==="
timeout 20 docker run --rm docker.m.daocloud.io/library/php:8.2-fpm php -r 'echo "container-net-ok\n";' 2>&1 | tail -2

echo
echo "=== 5. 已有代理容器/端口 ==="
ss -lntp 2>/dev/null | grep -E ':(17887|17889|7890) ' || echo NO_PROXY

echo
echo "=== 6. /data 空间（放构建上下文用）==="
df -h /data 2>&1 | tail -2
'''

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def probe(title, host, user, pw, cmd, t=180):
    print('#' * 70); print(f'# {title}  ({host})'); print('#' * 70)
    try:
        c = mk(host, user, pw)
        _, out, err = c.exec_command(cmd.replace('IMGX', 'moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64'), timeout=t)
        print(out.read().decode('utf-8', 'replace'))
        e = err.read().decode('utf-8', 'replace')
        if e.strip(): print('[stderr]', e[:600])
        c.close()
    except Exception as ex:
        print('FAIL:', type(ex).__name__, ex)
    print()

threads = [
    threading.Thread(target=probe, args=('mac-arm64', '10.0.33.68', 'admin', '5555', MAC_CMD, 200)),
    threading.Thread(target=probe, args=('155', '10.0.30.155', 'kerr', 'hdfs@100.com', C155_CMD, 200)),
]
for t in threads: t.start()
for t in threads: t.join()
