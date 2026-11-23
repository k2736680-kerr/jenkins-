import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 1. composer.lock 是什么 ##########"
ls -la composer.lock
echo "--- 它在 git 里吗 ---"
git ls-files composer.lock
echo "--- 最后修改它的提交 ---"
git log -3 --oneline -- composer.lock

echo
echo "########## 2. 出问题的那个包 ##########"
echo "--- composer.json 里有没有声明它 ---"
grep -n "css-selector\|css-to-inline" composer.json || echo "  没有直接声明（是间接依赖）"
echo
echo "--- composer.lock 里锁的版本 ---"
python3 - <<'PY'
import json
d = json.load(open('composer.lock'))
for key in ('packages', 'packages-dev'):
    for p in d.get(key, []):
        if 'css-selector' in p['name'] or 'css-to-inline' in p['name']:
            print(f"  [{key}] {p['name']} = {p['version']}")
            print(f"          requires: {p.get('require', {})}")
PY

echo
echo "########## 3. 谁依赖了它 ##########"
python3 - <<'PY'
import json
d = json.load(open('composer.lock'))
target = 'symfony/css-selector'
for key in ('packages', 'packages-dev'):
    for p in d.get(key, []):
        req = p.get('require', {})
        if target in req:
            print(f"  {p['name']} ({p['version']}) 需要 {target} {req[target]}")
PY

echo
echo "########## 4. lock 是怎么产生的（history） ##########"
git log --oneline -5 2>&1 | head -5
echo "--- 最近谁动过依赖 ---"
git log --oneline -3 -- composer.json composer.lock
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:300])
c.close()
