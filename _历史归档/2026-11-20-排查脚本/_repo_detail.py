import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "############ docker/8.2/ 现有内容 ############"
ls -la docker/8.2/

echo
echo "############ 现有 8.2/Dockerfile ############"
cat docker/8.2/Dockerfile 2>/dev/null | head -60

echo
echo "############ .dockerignore（仓根） ############"
cat .dockerignore

echo
echo "############ git 状态（有无未提交改动） ############"
git status --short | head -20
echo "--- 分支 ---"
git branch --show-current
git log --oneline -1

echo
echo "############ composer.json 的 php / 扩展要求 ############"
python3 -c "
import json
d=json.load(open('composer.json'))
print('require:', json.dumps(d.get('require',{}), indent=2, ensure_ascii=False))
" 2>&1 | head -25
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()