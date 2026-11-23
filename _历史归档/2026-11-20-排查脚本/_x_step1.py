import sys, threading, time, paramiko
sys.stdout.reconfigure(encoding='utf-8')

REG = 'moyoung-ap-southeast-1.cr.volces.com/service'

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=300):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8', 'replace'), err.read().decode('utf-8', 'replace')

# ============ A. mac：证实「镜像不能直接跑」的原因 ============
def mac_check():
    print('#' * 70); print('# A. mac — 已推镜像启动失败的原因'); print('#' * 70)
    c = mk('10.0.33.68', 'admin', '5555')
    o, e = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
IMG=moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64

echo "--- 1. 默认 ENTRYPOINT/CMD ---"
$D inspect -f 'Entrypoint={{json .Config.Entrypoint}} Cmd={{json .Config.Cmd}}' $IMG

echo
echo "--- 2. 不带参数 docker run（模拟 compose 起容器）---"
$D run --rm $IMG 2>&1 | tail -3
echo "exit=$?"

echo
echo "--- 3. 显式给对 entrypoint，能否正常起 ---"
$D run --rm --entrypoint /usr/local/sbin/php-fpm $IMG -F -R -t 2>&1 | tail -6

echo
echo "--- 4. 构建进度 ---"
date '+now=%H:%M:%S'
tail -2 ~/php-runtime-test/build.log
grep -cE '^#5 .*Get:' ~/php-runtime-test/build.log || true
''', 180)
    print(o)
    if e.strip(): print('[stderr]', e[:500])
    c.close(); print()

# ============ B. 155：启动 amd64 基础层构建 ============
def amd64_build():
    print('#' * 70); print('# B. 155 — 启动 amd64 基础层构建'); print('#' * 70)
    c = mk('10.0.30.155', 'kerr', 'hdfs@100.com')

    local = r'D:\AutoTestTools\Projects\jenkins自动化\定稿\php-runtime.Dockerfile'
    sftp = c.open_sftp()
    o, _ = run(c, 'mkdir -p /data/build/php-runtime && echo ok', 30)
    sftp.put(local, '/data/build/php-runtime/Dockerfile')
    sftp.close()
    print('Dockerfile 已上传 /data/build/php-runtime/')

    o, e = run(c, r'''
cd /data/build/php-runtime || exit 1
md5sum Dockerfile
pkill -f "php-runtime:8.2-v1-amd64" 2>/dev/null && echo "killed old" || echo "no old build"
rm -f build.log
nohup env DOCKER_BUILDKIT=1 docker build \
  --platform linux/amd64 \
  -t moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-v1-amd64 \
  -f Dockerfile . > build.log 2>&1 &
echo "STARTED pid=$!"
sleep 12
echo "--- 前 12 行 ---"
head -12 build.log
''', 120)
    print(o)
    if e.strip(): print('[stderr]', e[:400])

    c.close()

t1 = threading.Thread(target=mac_check)
t2 = threading.Thread(target=amd64_build)
t1.start(); t2.start(); t1.join(); t2.join()
