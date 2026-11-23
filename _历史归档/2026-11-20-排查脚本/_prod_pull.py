import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

REG = 'moyoung-ap-southeast-1.cr.volces.com'

# 让正式服直接试 docker pull（它会用 docker 自己的并发下载）
cmd = f'''
docker exec jenkins sh -c '
timeout 300 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \\
  -o IdentitiesOnly=yes -o ConnectTimeout=10 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\\$(id -u)
export DOCKER_HOST=unix:///run/user/\\$(id -u)/docker.sock

echo === 登录 ===
docker login {REG} -u \\"kerr@56313404\\" -p \\"Moyoung0808@\\" 2>&1 | tail -1

echo
echo === 开始拉取（限时 240 秒看进度）===
date +%H:%M:%S
timeout 240 docker pull --platform linux/arm64 {REG}/service/php-runtime:8.2-fpm-arm64 2>&1 | tail -15
echo \\"RC=\\$?\\"
date +%H:%M:%S

echo
echo === 是否成功 ===
docker images | grep php-runtime || echo NOT_YET
" 2>&1 | tail -30'
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()