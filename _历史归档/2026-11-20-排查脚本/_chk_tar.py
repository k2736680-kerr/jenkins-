import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 检查包里混进了什么 ##########"
echo "--- vendor? ---"
tar tzf /tmp/vega-src.tar.gz | grep -c '^\./vendor/' || echo 0
echo "--- .git? ---"
tar tzf /tmp/vega-src.tar.gz | grep -c '^\./\.git/' || echo 0
echo "--- node_modules? ---"
tar tzf /tmp/vega-src.tar.gz | grep -c '^\./node_modules/' || echo 0
echo "--- tests? ---"
tar tzf /tmp/vega-src.tar.gz | grep -c '^\./tests/' || echo 0
echo "--- 旧 docker 目录? ---"
tar tzf /tmp/vega-src.tar.gz | grep -cE '^\./docker/(7\.4|7\.4-prod|8\.0|8\.1|8\.2)/' || echo 0
echo "--- 体积最大的 15 个文件 ---"
tar tzvf /tmp/vega-src.tar.gz 2>/dev/null | sort -k3 -n -r | head -15 | awk '{printf "  %10d  %s\n", $3, $6}'
'''

_, out, err = c.exec_command(cmd, timeout=300)
print(out.read().decode('utf-8', 'replace'))
c.close()
