import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

REG = 'moyoung-ap-southeast-1.cr.volces.com'

# 用 nohup 在正式服后台拉，不受 SSH 断开影响
cmd = f'''
docker exec jenkins sh -c '
timeout 60 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \\
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 "
cat > /tmp/pull-img.sh <<\\"EOS\\"
#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/\\$(id -u)
export DOCKER_HOST=unix:///run/user/\\$(id -u)/docker.sock
echo \\"start \\$(date +%H:%M:%S)\\"
docker pull --platform linux/arm64 {REG}/service/php-runtime:8.2-fpm-arm64
echo \\"rc=\\$? end \\$(date +%H:%M:%S)\\"
docker images | grep php-runtime
EOS
chmod +x /tmp/pull-img.sh

echo === 停掉旧进程 ===
pkill -f \\"docker pull\\" 2>/dev/null; echo done

echo === 后台启动 ===
nohup /tmp/pull-img.sh > /tmp/pull.log 2>&1 &
echo \\"pid=\\$!\\"
sleep 5
echo === 日志开头 ===
head -5 /tmp/pull.log
" 2>&1 | tail -12'
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
c.close()