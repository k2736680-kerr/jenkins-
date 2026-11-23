import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

WORKERS = {
    'worker-01': '10.0.30.50',
    'worker-02': '10.0.30.52',
    'worker-03': '10.0.30.53',
    'worker-04': '10.0.30.54',
    'worker-05': '10.0.30.55',
}
CREDS = [('hadoop', 'hdfs@100.com'), ('kerr', 'hdfs@100.com'), ('jenkins', 'hdfs@100.com'),
         ('root', 'hdfs@100.com'), ('deploy', 'hdfs@100.com')]

def mk(host, user, pw, timeout=8):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=60):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8','replace'), err.read().decode('utf-8','replace')

found = {}
def probe(name, ip):
    for u, p in CREDS:
        try:
            c = mk(ip, u, p)
            o, _ = run(c, 'hostname; whoami; uname -m; command -v docker; docker version --format "{{.Server.Version}}" 2>&1 | head -1', 20)
            c.close()
            found[name] = (ip, u, p, o.strip())
            return
        except Exception:
            continue
    found[name] = None

ths = [threading.Thread(target=probe, args=(n, ip)) for n, ip in WORKERS.items()]
for t in ths: t.start()
for t in ths: t.join()

print('=== worker SSH 探测 ===')
for name, ip in WORKERS.items():
    r = found.get(name)
    if r:
        print(f'{name} {ip}  OK  {r[1]}/{r[2]}')
        print('    ' + r[3].replace('\n', ' | '))
    else:
        print(f'{name} {ip}  --')

print()
print('=== mac 构建进度 ===')
c = mk('10.0.33.68', 'admin', '5555')
o, _ = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
date '+now=%H:%M:%S'
tail -2 ~/php-runtime-test/build.log
ls -la ~/php-runtime-test/build.log
''', 40)
print(o)
c.close()
