import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 打包业务代码（排除不该进的）##########"
rm -f /tmp/vega-src.tar.gz
tar czf /tmp/vega-src.tar.gz \
  --exclude='.git' \
  --exclude='vendor' \
  --exclude='node_modules' \
  --exclude='storage/logs/*' \
  --exclude='storage/framework/cache/*' \
  --exclude='storage/framework/sessions/*' \
  --exclude='storage/framework/views/*' \
  --exclude='bootstrap/cache/*.php' \
  --exclude='.env' \
  --exclude='tests' \
  --exclude='docs' \
  --exclude='docker/7.4' \
  --exclude='docker/7.4-prod' \
  --exclude='docker/8.0' \
  --exclude='docker/8.1' \
  --exclude='docker/8.2' \
  . 2>&1 | head -5

echo "--- 包大小 ---"
ls -lh /tmp/vega-src.tar.gz

echo
echo "########## 包内容抽查 ##########"
echo "--- 顶层 ---"
tar tzf /tmp/vega-src.tar.gz | head -15
echo "--- 总文件数 ---"
tar tzf /tmp/vega-src.tar.gz | wc -l
echo "--- 确认没有 vendor/.git ---"
tar tzf /tmp/vega-src.tar.gz | grep -cE '^\./vendor/|^\./\.git/' || echo "0（正确）"
echo "--- docker 目录里有什么 ---"
tar tzf /tmp/vega-src.tar.gz | grep '^\./docker/' | head -10
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()
