import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.33.68', username='admin', password='5555', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"

echo "=== 删除前 ==="
docker images | grep -E 'php-runtime|vega' || echo "NONE"

echo
echo "=== 删除 php-runtime ==="
docker rmi -f moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64 2>&1 | tail -2

echo
echo "=== 删除测试镜像 ==="
docker rmi -f php-runtime:8.2-v1-arm64-test 2>&1 | tail -1
docker rmi -f php-runtime:8.2-fpm 2>&1 | tail -1

echo
echo "=== 删除后 ==="
docker images | grep -E 'php-runtime|vega' || echo "CLEAN_无相关镜像"

echo
echo "=== 我留下的临时目录 ==="
rm -rf ~/php-runtime-test 2>/dev/null && echo "已删 ~/php-runtime-test" || echo "无该目录"
rm -f /tmp/php-runtime.Dockerfile 2>/dev/null && echo "已删 /tmp/php-runtime.Dockerfile" || echo "无该文件"

echo
echo "=== 最终镜像列表 ==="
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}}' | head -10
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:300])
c.close()