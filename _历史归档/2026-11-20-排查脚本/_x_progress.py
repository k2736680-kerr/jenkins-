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

def mac():
    print('#' * 70); print('# mac — arm64 定稿 Dockerfile 构建进度'); print('#' * 70)
    c = mk('10.0.33.68', 'admin', '5555')
    o, _ = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
date '+now=%H:%M:%S'
echo "--- 尾部 ---"
tail -3 ~/php-runtime-test/build.log
echo "--- 各阶段状态 ---"
grep -E '^#[0-9]+ (DONE|CACHED|ERROR)' ~/php-runtime-test/build.log | tail -8
echo "--- 下载速率估计（首末 Get 时间差）---"
grep -E '^#5 [0-9.]+ Get:1 |^#5 [0-9.]+ Get:[0-9]+ ' ~/php-runtime-test/build.log | sed -n '1p;$p'
echo "--- 进程 ---"
pgrep -fl "docker build" | head -2
''', 60)
    print(o); c.close(); print()

def host155():
    print('#' * 70); print('# 155 — amd64 基础层构建进度'); print('#' * 70)
    c = mk('10.0.30.155', 'kerr', 'hdfs@100.com')
    o, e = run(c, r'''
date '+now=%H:%M:%S'
cd /data/build/php-runtime || exit 1
wc -l build.log
tail -6 build.log
echo "--- 进程 ---"
pgrep -fl "php-runtime:8.2-v1-amd64" | head -2 || echo NOT_RUNNING
echo "--- 镜像 ---"
docker images --format '{{.Repository}}:{{.Tag}} {{.Size}}' | grep php-runtime || echo NONE
''', 60)
    print(o)
    if e.strip(): print('[stderr]', e[:300])
    c.close(); print()

t1 = threading.Thread(target=mac); t2 = threading.Thread(target=host155)
t1.start(); t2.start(); t1.join(); t2.join()