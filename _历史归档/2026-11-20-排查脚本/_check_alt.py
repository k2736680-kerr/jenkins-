import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
IMG=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm

echo "=== 155 上这个 arm64 镜像的详情 ==="
docker inspect $IMG --format 'Arch={{.Architecture}} OS={{.Os}} Size={{.Size}}' 2>&1

echo
echo "=== PHP 版本 + 扩展 ==="
docker run --rm --platform linux/arm64 --entrypoint php $IMG -v 2>&1 | head -2
echo "--- 扩展 ---"
docker run --rm --platform linux/arm64 --entrypoint php $IMG -m 2>&1 | tr '\n' ' '

echo
echo
echo "=== 关键：里面有没有 nginx ==="
docker run --rm --platform linux/arm64 --entrypoint sh $IMG -c \
  'command -v nginx || echo NO_NGINX; command -v php-fpm || echo NO_FPM; command -v composer || echo NO_COMPOSER' 2>&1

echo
echo "=== 有没有业务代码（有的话不能当基础镜像）==="
docker run --rm --platform linux/arm64 --entrypoint sh $IMG -c \
  'ls /var/www/html 2>/dev/null | head -8; echo "---"; cat /var/www/html/composer.json 2>/dev/null | head -3 || echo NO_CODE' 2>&1

echo
echo "=== 这个镜像是怎么构建的（看 history）==="
docker history $IMG --format '{{.CreatedBy}}' --no-trunc 2>&1 | head -12 | cut -c1-120
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()