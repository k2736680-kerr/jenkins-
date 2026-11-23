import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== pull 进程运行时长 ==="
ps -o pid,etime,stat,cmd -p 3691667 2>/dev/null

echo
echo "=== 到仓库的网络是否通、快不快 ==="
timeout 20 curl -s -o /dev/null -w "registry_root=%{http_code} time=%{time_total}s\n" \
  https://moyoung-ap-southeast-1.cr.volces.com/v2/ 2>&1

echo
echo "=== 155 出网带宽粗测（下载 10MB 计时）==="
timeout 30 curl -s -o /dev/null -w "aliyun_10MB=%{speed_download} B/s time=%{time_total}s\n" \
  --max-time 25 -r 0-10485760 https://mirrors.aliyun.com/debian/dists/trixie/Release 2>&1 || echo "测速失败"

echo
echo "=== docker 磁盘写入（看 pull 是否在动）==="
for i in 1 2 3; do
  sleep 3
  docker system df 2>/dev/null | awk 'NR==2 {print "  images_size="$4}'
done

echo
echo "=== 仓库内网直连速度（火山是否在内网）==="
timeout 15 curl -s -o /dev/null -w "volc_time=%{time_total}s code=%{http_code}\n" \
  https://moyoung-ap-southeast-1.cr.volces.com/service/ 2>&1

echo
echo "=== 有没有配置 docker 代理 ==="
cat /home/kerr/.docker/config.json 2>/dev/null | head -15
echo "--- daemon 代理 ---"
docker info 2>/dev/null | grep -i proxy || echo "NO_PROXY_CONFIG"
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
c.close()