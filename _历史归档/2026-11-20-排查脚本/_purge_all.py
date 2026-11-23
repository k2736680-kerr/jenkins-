import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
set +e

echo "############ A. 删除 155 上所有 vega 镜像 ############"
for img in $(docker images --format '{{.Repository}}:{{.Tag}}' | grep -i 'vega-server'); do
  echo "删除 $img"
  docker rmi -f "$img" 2>&1 | tail -1
done

echo
echo "############ B. 清理 155 上的构建残留 ############"
echo "--- 旧构建目录 ---"
ls -d /home/kerr/vega-build/docker/8.2-prod /home/kerr/vega-build/docker/8.2-fpm \
      /home/kerr/php-runtime 2>/dev/null
rm -rf /home/kerr/vega-build/docker/8.2-prod /home/kerr/vega-build/docker/8.2-fpm 2>/dev/null && echo "已删 8.2-prod / 8.2-fpm"
rm -rf /home/kerr/php-runtime 2>/dev/null && echo "已删 php-runtime 构建目录"

echo
echo "--- 构建缓存 ---"
docker builder prune -af 2>&1 | tail -2

echo
echo "############ C. 确认 155 无 vega 镜像 ############"
docker images --format '{{.Repository}}:{{.Tag}}' | grep -i vega || echo "CLEAN — 无 vega 镜像"

echo
echo "############ D. 清理正式服 ############"
docker exec jenkins sh -c '
timeout 120 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\$(id -u)
export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock
echo [1] 删容器
docker rm -f vega-php vega-nginx vega-server 2>&1 | head -3
echo [2] 删镜像
for img in \$(docker images --format \"{{.Repository}}:{{.Tag}}\" | grep -i vega); do
  echo \"  删除 \$img\"
  docker rmi -f \"\$img\" 2>&1 | tail -1
done
echo [3] 确认
docker images --format \"{{.Repository}}:{{.Tag}}\" | grep -i vega || echo CLEAN_无vega镜像
docker ps -a --format \"{{.Names}}\" | grep -i vega || echo CLEAN_无容器
echo [4] stack 目录
ls -la /data/stacks/vega-server/
" 2>&1 | tail -25'
'''

_, out, err = c.exec_command(cmd, timeout=900)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:500])
c.close()