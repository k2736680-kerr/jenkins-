import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "########## arm64 构建机的可行性 ##########"
echo "机 10.0.33.68 是 Apple M4，arm64 原生，不用 qemu"
echo
echo "--- 155 能否 ssh 到它 ---"
for u in admin deploy kerr; do
  r=$(timeout 8 ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o ConnectTimeout=6 \
      $u@10.0.33.68 'uname -m' 2>&1 | tail -1)
  echo "  $u@10.0.33.68 -> $r"
done

echo
echo "--- Jenkins 里 mac-arm64 节点是否在线 ---"
docker exec jenkins sh -c 'cat /var/jenkins_home/nodes/mac-arm64/config.xml 2>/dev/null | grep -E "host|label|remoteFS" | head -5' 2>&1 || echo "NO_NODE"

echo
echo "########## 对比：两种构建方式 ##########"
echo "155  (x86)  : 需要 qemu 模拟 arm64，composer 慢 3-5 倍"
echo "mac  (arm64): 原生，无模拟开销"
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
c.close()