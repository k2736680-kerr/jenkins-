import sys, threading, paramiko, re
sys.stdout.reconfigure(encoding='utf-8')

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=120):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8', 'replace'), err.read().decode('utf-8', 'replace')

# ---------- 1) 从 155 找 worker 的 IP ----------
print('#' * 70); print('# 1. 从 155 找 worker 节点 IP'); print('#' * 70)
c = mk('10.0.30.155', 'kerr', 'hdfs@100.com')
o, e = run(c, r'''
docker exec jenkins sh -c '
for d in /var/jenkins_home/nodes/*/; do
  n=$(basename "$d")
  host=$(grep -o "<host>[^<]*</host>" "$d/config.xml" 2>/dev/null | head -1 | sed "s/<[^>]*>//g")
  launcher=$(grep -o "JNLPLauncher\|SSHLauncher\|command>" "$d/config.xml" 2>/dev/null | head -1)
  echo "$n | host=${host:-JNLP} | $launcher"
done' 2>&1
echo "--- 节点在线状态 ---"
docker exec jenkins sh -c 'ls /var/jenkins_home/nodes/' 2>&1
echo "--- 从容器外看 known hosts / ssh 配置 ---"
grep -E '^10\.0\.30\.' /etc/hosts 2>/dev/null | head -10 || echo "no hosts entries"
''', 120)
print(o)
if e.strip(): print('[stderr]', e[:400])
c.close()

# ---------- 2) 试探 worker-01..05 ----------
print()
print('#' * 70); print('# 2. 试探 worker 节点 SSH / docker / 出网'); print('#' * 70)
WORKERS = ['10.0.30.51', '10.0.30.52', '10.0.30.53', '10.0.30.54', '10.0.30.55',
           '10.0.30.61', '10.0.30.62', '10.0.30.63']
CREDS = [('hadoop', 'hdfs@100.com'), ('kerr', 'hdfs@100.com'), ('deploy', 'hdfs@100.com')]

results = {}
def try_login(ip):
    for u, p in CREDS:
        try:
            c = mk(ip, u, p, 6)
            o, e = run(c, 'hostname; whoami; uname -m', 10)
            c.close()
            results[ip] = (u, p, o.strip())
            return
        except Exception:
            continue
    results[ip] = None

ths = [threading.Thread(target=try_login, args=(ip,)) for ip in WORKERS]
for t in ths: t.start()
for t in ths: t.join()

for ip in WORKERS:
    r = results.get(ip)
    if r:
        print(f'{ip:16} LOGIN OK  {r[0]}/{r[1]}   {r[2].replace(chr(10), " | ")}')
    else:
        print(f'{ip:16} --')

# ---------- 3) mac 构建进度 ----------
print()
print('#' * 70); print('# 3. mac 当前构建进度'); print('#' * 70)
c = mk('10.0.33.68', 'admin', '5555')
o, e = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
date '+now=%H:%M:%S'
tail -3 ~/php-runtime-test/build.log
echo "--- 当前阶段（#N 编号）---"
grep -oE '^#[0-9]+ ' ~/php-runtime-test/build.log | sort -u | tr '\n' ' '
echo
echo "--- 已完成阶段 ---"
grep -E '^#[0-9]+ (DONE|CACHED)' ~/php-runtime-test/build.log | tail -8 || echo "无 DONE"
''', 60)
print(o)
c.close()
