import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "########## 1. Jenkins 里的节点与凭据 ##########"
docker exec jenkins sh -c 'ls /var/jenkins_home/nodes/ 2>/dev/null' 2>&1

echo
echo "########## 2. jenkins 容器内能否拉（它是 root，配置可能不同）##########"
docker exec jenkins sh -c 'command -v docker >/dev/null 2>&1 && echo HAS_DOCKER || echo NO_DOCKER_IN_JENKINS'

echo
echo "########## 3. 155 上的 docker 是否能通过 daemon 代理拉 ##########"
echo "--- 看 dockerd 完整环境 ---"
systemctl show docker --property=Environment 2>&1 | head -2
echo "--- 临时给 dockerd 加代理需要 root，先看能不能 sudo ---"
sudo -n true 2>&1 && echo "HAS_SUDO" || echo "NO_SUDO"

echo
echo "########## 4. 关键：测 155 到火山 blob 的实际 TCP 表现 ##########"
timeout 20 curl -sv -H "Authorization: Bearer x" -r 0-1048576 \
  -o /dev/null "https://moyoung-ap-southeast-1.cr.volces.com/v2/service/php-runtime/blobs/sha256:acd43e9bebc37bc4ba7a5f47bd7598913337803e53d468f37d940f11f5d5f1ef" 2>&1 | \
  grep -E 'Connected|TLS|HTTP|timed out|Operation' | head -8

echo
echo "########## 5. 155 到火山其他服务（不同域名/IP） ##########"
for host in moyoung-ap-southeast-1.cr.volces.com moyoung-cn-beijing.cr.volces.com; do
  ip=$(getent hosts $host 2>/dev/null | awk '{print $1}' | head -1)
  echo "  $host -> ${ip:-解析失败}"
  if [ -n "$ip" ]; then
    timeout 6 bash -c "echo > /dev/tcp/$ip/443" 2>&1 && echo "    443 OPEN" || echo "    443 CLOSED"
  fi
done
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()