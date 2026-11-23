import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== 杀掉重复的 pull（保留最新的一个）==="
# 3392... 是旧命令残留，先杀老的
kill -9 3592855 3593185 2>/dev/null && echo "killed old pull" || echo "old not found"
sleep 2
echo
echo "=== 剩余 pull 进程 ==="
pgrep -af 'docker pull' | head -3 || echo NO_PULL
echo
echo "=== 镜像 ==="
docker images | grep php-runtime || echo NOT_YET
'''

_, out, err = c.exec_command(cmd, timeout=90)
print(out.read().decode('utf-8', 'replace'))
c.close()