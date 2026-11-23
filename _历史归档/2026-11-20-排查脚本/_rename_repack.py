import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 1. 改名 8.2-fpm-r6 → 8.2-fpm ##########"
if [ -d docker/8.2-fpm-r6 ]; then
  rm -rf docker/8.2-fpm 2>/dev/null
  mv docker/8.2-fpm-r6 docker/8.2-fpm
  echo "  已改名"
else
  echo "  8.2-fpm-r6 不存在"
fi
ls -la docker/8.2-fpm/ 2>/dev/null

echo
echo "########## 2. Dockerfile 里如果引用了旧路径，要同步改 ##########"
grep -n "8.2-fpm-r6" docker/8.2-fpm/* 2>/dev/null || echo "  无旧路径引用"

echo
echo "########## 3. 重新打包（用新目录名）##########"
rm -f /tmp/vega-src.tar.gz
tar czf /tmp/vega-src.tar.gz \
  --exclude='./.git' \
  --exclude='./vendor' \
  --exclude='./node_modules' \
  --exclude='./storage/logs/*' \
  --exclude='./storage/framework/cache/*' \
  --exclude='./storage/framework/sessions/*' \
  --exclude='./storage/framework/views/*' \
  --exclude='./bootstrap/cache/*.php' \
  --exclude='./.env' \
  --exclude='./tests' \
  --exclude='./docs' \
  --exclude='./docker/7.4' \
  --exclude='./docker/7.4-prod' \
  --exclude='./docker/8.0' \
  --exclude='./docker/8.1' \
  --exclude='./docker/8.2' \
  . 2>&1 | head -5

echo "  包大小: $(ls -lh /tmp/vega-src.tar.gz | awk '{print $5}')"
echo "  文件数: $(tar tzf /tmp/vega-src.tar.gz | wc -l)"

echo
echo "########## 4. 确认目录名 ##########"
echo "--- 包里的 docker 目录 ---"
tar tzf /tmp/vega-src.tar.gz | grep '^\./docker/' | head -10
echo "--- 确认没有 8.2-fpm-r6 残留 ---"
tar tzf /tmp/vega-src.tar.gz | grep -c '8.2-fpm-r6' || echo "0（正确）"
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()
