import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

REG = 'moyoung-ap-southeast-1.cr.volces.com'
IMG = f'{REG}/service/php-runtime:8.2-fpm-arm64'

# 把脚本直接写进正式服，避免嵌套引号问题
cmd = f'''
docker exec jenkins sh -c 'cat > /tmp/mkpull.sh <<"OUTER"
#!/bin/bash
ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 "bash -s" <<"EOS"
cat > /tmp/pull-img.sh <<"INNER"
#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/\\$(id -u)
export DOCKER_HOST=unix:///run/user/\\$(id -u)/docker.sock
nohup docker pull --platform linux/arm64 {IMG} > /tmp/pull.log 2>&1 &
echo started pid=\\$!
EOS
chmod +x /tmp/pull-img.sh
bash /tmp/pull-img.sh
sleep 3
echo --- log ---
head -8 /tmp/pull.log 2>/dev/null
EOS
OUTER
chmod +x /tmp/mkpull.sh
bash /tmp/mkpull.sh 2>&1 | tail -15'
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()