import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "############ 1. 找业务仓 ############"
for d in /home/kerr/vega-build /home/kerr/vega-server /home/hadoop/Projects/vega-server \
         /home/kerr/Projects/vega-server /data/projects/vega-server; do
  [ -d "$d" ] && echo "FOUND: $d" && ls "$d" | head -8 && echo "---"
done

echo
echo "############ 2. 全盘找 composer.json 里有 vega 的 ############"
find /home -maxdepth 4 -name composer.json -path '*vega*' 2>/dev/null | head -5

echo
echo "############ 3. vega-build 目录详情 ############"
if [ -d /home/kerr/vega-build ]; then
  ls -la /home/kerr/vega-build/ | head -20
  echo "--- docker/ 子目录 ---"
  find /home/kerr/vega-build/docker -type f 2>/dev/null | head -20
  echo "--- git 状态 ---"
  git -C /home/kerr/vega-build log --oneline -3 2>&1 | head -3
fi
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:300])
c.close()