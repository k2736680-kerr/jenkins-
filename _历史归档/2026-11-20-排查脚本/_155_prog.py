import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "########## 155 拉广州基础镜像进度 ##########"
pgrep -af "docker pull" | head -2 || echo "  无 pull 进程"
echo
echo "--- 镜像是否到位 ---"
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}}' | grep php-runtime || echo "  尚未完成"
echo
echo "--- 磁盘（看是否在写）---"
docker system df 2>/dev/null | head -3
'''

_, o, _ = c.exec_command(cmd, timeout=120)
print(o.read().decode('utf-8', 'replace'))
c.close()
