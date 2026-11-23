import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "############ 1. 基础镜像是否已拉下来 ############"
docker images | grep -E 'php-runtime|REPOSITORY' || echo "NONE"

echo
echo "############ 2. 尺寸与架构 ############"
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}} | {{.ID}}' | grep php-runtime || echo NONE

echo
echo "############ 3. binfmt 是否就绪（跨架构必需）############"
ls /proc/sys/fs/binfmt_misc/ 2>/dev/null | head -10
echo "--- 具体看 aarch64 ---"
cat /proc/sys/fs/binfmt_misc/qemu-aarch64 2>/dev/null | head -3 || echo "NO_QEMU_AARCH64"

echo
echo "############ 4. buildx builder ############"
docker buildx ls 2>&1 | head -8
'''

_, out, err = c.exec_command(cmd, timeout=120)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()