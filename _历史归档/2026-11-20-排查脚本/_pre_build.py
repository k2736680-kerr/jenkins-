import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "############ 1. 前置检查 ############"
echo "arch: $(uname -m)"
echo "buildx: $(docker buildx version 2>&1 | head -1)"
echo "--- 是否已注册 binfmt（跨架构必需）---"
ls /proc/sys/fs/binfmt_misc/ 2>/dev/null | grep -i 'aarch64\|arm' | head -3 || echo "NO_BINFMT"
echo "--- 本地有没有基础镜像 ---"
docker images | grep php-runtime || echo "NOT_LOCAL"

echo
echo "############ 2. 拉基础镜像 ############"
docker login moyoung-ap-southeast-1.cr.volces.com \
  -u 'kerr@56313404' -p 'Moyoung0808@' 2>&1 | tail -1
docker pull --platform linux/arm64 \
  moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64 2>&1 | tail -3
'''

_, out, err = c.exec_command(cmd, timeout=600)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()