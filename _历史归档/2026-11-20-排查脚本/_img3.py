import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

script = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

VH=/data/volumes/vega-server

echo "########## 1. 正确路径测试（带 /uploads 前缀）##########"
P=/uploads/face-download/3hmLj78C2FMCp1AaUUzS1hEDUxQ14fQ9/oyjQSZVVxnC2Xqlj.png
echo "  路径: $P"
curl -s -m 8 -D - -o /dev/null "http://127.0.0.1:19999$P" 2>&1 | head -8
echo
echo "  --- 再测一次带状态码 ---"
curl -s -m 8 -o /dev/null -w "  HTTP=%{http_code} size=%{size_download} type=%{content_type}\n" "http://127.0.0.1:19999$P"

echo
echo "########## 2. 容器内文件是否可见 ##########"
docker exec vega-server-php sh -c 'ls -l /var/www/html/public/uploads/face-download/3hmLj78C2FMCp1AaUUzS1hEDUxQ14fQ9/oyjQSZVVxnC2Xqlj.png 2>&1'
echo "--- nginx 容器 ---"
docker exec vega-server-nginx sh -c 'ls -l /var/www/html/public/uploads/face-download/3hmLj78C2FMCp1AaUUzS1hEDUxQ14fQ9/oyjQSZVVxnC2Xqlj.png 2>&1'

echo
echo "########## 3. nginx 配置里的 root ##########"
docker exec vega-server-nginx sh -c 'grep -E "root|try_files|location" /etc/nginx/conf.d/default.conf'

echo
echo "########## 4. 实测：nginx 容器内直接 curl 自己 ##########"
docker exec vega-server-nginx sh -c 'curl -s -m 5 -o /dev/null -w "  容器内自测: %{http_code}\n" "http://127.0.0.1/uploads/face-download/3hmLj78C2FMCp1AaUUzS1hEDUxQ14fQ9/oyjQSZVVxnC2Xqlj.png"' 2>&1

echo
echo "########## 5. 新上传测试：模拟写文件 ##########"
docker exec vega-server-php sh -c 'echo "test-$(date +%s)" > /var/www/html/public/uploads/_write_test.txt && echo "写入 OK" && ls -l /var/www/html/public/uploads/_write_test.txt'
echo "--- 宿主能看到吗 ---"
ls -l $VH/uploads/_write_test.txt 2>&1
echo "--- HTTP 能访问吗 ---"
curl -s -m 5 -o /dev/null -w "  HTTP=%{http_code}\n" "http://127.0.0.1:19999/uploads/_write_test.txt"
docker exec vega-server-php rm -f /var/www/html/public/uploads/_write_test.txt 2>/dev/null
'''

sftp = c.open_sftp()
with sftp.file('/tmp/img3.sh', 'w') as f:
    f.write(script)
sftp.close()
c.exec_command('docker cp /tmp/img3.sh jenkins:/tmp/img3.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/img3.sh deploy@10.0.10.14:/tmp/img3.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/img3.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/img3drv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/img3drv.sh jenkins:/tmp/img3drv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/img3drv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
c.close()
