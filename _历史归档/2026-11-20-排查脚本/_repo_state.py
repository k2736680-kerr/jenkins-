import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 1. 业务仓基本情况 ##########"
echo "--- git ---"
git log --oneline -1 2>&1
git status --short | head -10
echo "--- 总大小 ---"
du -sh . 2>/dev/null
echo "--- 各部分大小 ---"
du -sh .git vendor node_modules storage 2>/dev/null

echo
echo "########## 2. 关键文件是否齐全 ##########"
for f in composer.json composer.lock artisan public/index.php .dockerignore; do
  [ -e "$f" ] && echo "  OK   $f ($(stat -c %s "$f" 2>/dev/null) B)" || echo "  缺   $f"
done
echo "--- public 目录 ---"
ls public/ 2>/dev/null | head -8

echo
echo "########## 3. 排除这些后的大小（打包范围） ##########"
du -sh --exclude=.git --exclude=vendor --exclude=node_modules . 2>/dev/null

echo
echo "########## 4. docker 目录现状 ##########"
ls -d docker/*/ 2>/dev/null
echo "--- 8.2-fpm-r6（我推的）---"
ls docker/8.2-fpm-r6/ 2>/dev/null || echo "不存在"

echo
echo "########## 5. .dockerignore 内容 ##########"
cat .dockerignore
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:300])
c.close()
