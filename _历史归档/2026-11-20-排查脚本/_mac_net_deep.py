import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.33.68', username='admin', password='5555', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
REG=moyoung-ap-southeast-1.cr.volces.com

echo "########## 1. DNS 能解析吗 ##########"
echo "--- 系统 DNS ---"
scutil --dns 2>/dev/null | grep nameserver | head -3
echo "--- 解析 ---"
dig +short $REG 2>/dev/null || nslookup $REG 2>/dev/null | tail -3 || echo "dig/nslookup 都没有"
echo "--- ping IP ---"
host $REG 2>/dev/null | head -2

echo
echo "########## 2. curl 详细报错 ##########"
curl -sv -m 12 https://$REG/v2/ 2>&1 | head -12

echo
echo "########## 3. 走 Clash 代理试试 ##########"
curl -s -m 15 -x http://127.0.0.1:7897 -o /dev/null -w "  7897: %{http_code}\n" https://$REG/v2/ 2>&1

echo
echo "########## 4. docker 自己的代理配置 ##########"
docker run --rm --privileged --pid=host alpine:3.20 \
  nsenter -t 1 -m -u -i -n -p sh -c 'cat /etc/docker/daemon.json 2>/dev/null | head -25' 2>&1

echo
echo "########## 5. mac 上现有镜像的 RepoDigest 说明什么 ##########"
docker inspect moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64 \
  --format '{{json .RepoDigests}}' 2>&1
echo "--- 如果 RepoDigests 里有 digest，说明确实推送/拉取过 ---"
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()