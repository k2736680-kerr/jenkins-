import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=90):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8', 'replace'), err.read().decode('utf-8', 'replace')

def mac():
    c = mk('10.0.33.68', 'admin', '5555')
    o, _ = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
date '+%H:%M:%S'
grep -oE '^#[0-9]+ \[[0-9]+/[0-9]+\]' ~/php-runtime-test/build.log | tail -1
grep -E '^#[0-9]+ (DONE|CACHED)' ~/php-runtime-test/build.log | tail -4
tail -1 ~/php-runtime-test/build.log | cut -c1-140
''')
    print('[mac]'); print(o); c.close()

def h155():
    c = mk('10.0.30.155', 'kerr', 'hdfs@100.com')
    o, _ = run(c, r'''
date '+%H:%M:%S'
grep -oE '^#[0-9]+ \[[0-9]+/[0-9]+\]' /data/build/php-runtime/build.log | tail -1
tail -1 /data/build/php-runtime/build.log | cut -c1-140
''')
    print('[155]'); print(o); c.close()

t1 = threading.Thread(target=mac); t2 = threading.Thread(target=h155)
t1.start(); t2.start(); t1.join(); t2.join()