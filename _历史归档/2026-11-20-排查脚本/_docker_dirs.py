import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 所有 docker 子目录 ##########"
for d in docker/*/; do
  n=$(basename "$d")
  files=$(find "$d" -type f 2>/dev/null | wc -l)
  size=$(du -sh "$d" 2>/dev/null | cut -f1)
  firstline=$(head -3 "$d/Dockerfile" 2>/dev/null | grep -E "^FROM|^# " | head -1)
  echo "--- $n ($files 文件, $size) ---"
  echo "    FROM: ${firstline:-无 Dockerfile}"
  find "$d" -type f 2>/dev/null | head -6 | sed 's/^/    /'
done

echo
echo "########## 这些目录在 git 里的状态 ##########"
git ls-files docker/ | awk -F/ '{print $2}' | sort -u
echo "--- 未跟踪的 ---"
git status --porcelain docker/ | head -10

echo
echo "########## 历史什么时候用的（看 compose 文件引用）##########"
grep -rn "docker/" docker-compose.yml 2>/dev/null | head -5
echo "--- docker-compose.yml 内容 ---"
cat docker-compose.yml 2>/dev/null | head -25
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:300])
c.close()
