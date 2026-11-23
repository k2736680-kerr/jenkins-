import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== 1. 这个镜像的 digest 对应的层，155 上有没有缓存 ==="
# 基础镜像是从 php:8.2-fpm 派生的，官方 php:8.2-fpm 可能是同一批 layer
docker images | grep -E '^php |library/php' || echo "无 php 官方镜像"

echo
echo "=== 2. 155 上有没有任何已存在的 arm64 镜像可复用 ==="
docker images --format '{{.Repository}}:{{.Tag}}' | grep -iE 'php|vega' | head -15

echo
echo "=== 3. 检查之前 vega-server arm64 镜像在不在（那批 layer 可能被复用）==="
docker images | grep vega-server | head -8

echo
echo "=== 4. 关键：155 -> 正式服 的传输通道（内网快）==="
echo "--- 155 到 10.0.10.14 的延迟 ---"
time ping -c 3 -W 2 10.0.10.14 2>/dev/null | tail -2 || echo "ping不通"

echo
echo "=== 5. 正式服上是否已有这个基础镜像 ==="
docker exec jenkins sh -c '
timeout 20 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 \
  "export XDG_RUNTIME_DIR=/run/user/\$(id -u); export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock;
   docker images 2>&1 | grep -iE \"php-runtime|vega\" || echo NO_BASE_IMG" 2>&1 | tail -8'

echo
echo "=== 6. 155 上旧 vega arm64 镜像能不能直接当基础用（它含 PHP+扩展）==="
docker run --rm --platform linux/arm64 --entrypoint php \
  moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm \
  -v 2>&1 | head -3
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()