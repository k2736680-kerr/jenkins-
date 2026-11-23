import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== 拉取进程 ==="
pgrep -af 'docker pull' | head -3 || echo NO_PULL_PROC
echo
echo "=== 镜像是否已到位 ==="
docker images | grep php-runtime || echo NOT_YET
echo
echo "=== 磁盘变化（看是否在写入）==="
docker system df | head -3
'''

_, out, err = c.exec_command(cmd, timeout=90)
print(out.read().decode('utf-8', 'replace'))
c.close()