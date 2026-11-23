import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "########## 155 能否拉广州仓库（worker 同网段，可参考）##########"
REG=moyoung-cn-guangzhou.cr.volces.com
docker login $REG -u 'kerr@56313404' -p 'Moyoung0808@' 2>&1 | tail -1

echo
echo "--- 拉基础镜像（worker 也需要的）---"
date '+%H:%M:%S start'
docker pull --platform linux/arm64 $REG/service/php-runtime:8.2-fpm-arm64 2>&1 | tail -6
date '+%H:%M:%S end'

echo
echo "--- 结果 ---"
docker images --format '{{.Repository}}:{{.Tag}} | {{.Size}}' | grep php-runtime

echo
echo "########## qemu 跨架构能力 ##########"
cat /proc/sys/fs/binfmt_misc/qemu-aarch64 2>/dev/null | head -2
echo "--- buildx ---"
docker buildx version 2>&1 | head -1
'''

_, o, e = c.exec_command(cmd, timeout=1200)
print(o.read().decode('utf-8', 'replace'))
c.close()
