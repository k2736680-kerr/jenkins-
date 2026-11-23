import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

diag = r'''#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/$(id -u)
export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock

STACK=/data/stacks/vega-server
VH=/data/volumes/vega-server

echo "########## 1. 完整 .env 里的 CDN / 存储配置 ##########"
grep -iE "cdn|qiniu|qn-|ALI_|DISK|URL" $STACK/.env 2>/dev/null

echo
echo "########## 2. 直接测 CDN 连通性 ##########"
echo "--- 从正式服宿主机 ---"
curl -s -m 10 -o /dev/null -w "  https: http=%{http_code} time=%{time_total}s\n" https://qn-hscdn2.moyoung.com/ 2>&1
curl -s -m 10 -o /dev/null -w "  http : http=%{http_code} time=%{time_total}s\n" http://qn-hscdn2.moyoung.com/ 2>&1
echo "--- DNS 解析 ---"
getent hosts qn-hscdn2.moyoung.com 2>/dev/null || echo "  解析失败"

echo
echo "########## 3. 从容器内测 CDN ##########"
docker exec vega-server-php sh -c '
  echo "--- curl 测试 ---"
  if command -v curl >/dev/null 2>&1; then
    curl -s -m 10 -o /dev/null -w "  容器内 https: %{http_code} time=%{time_total}s\n" https://qn-hscdn2.moyoung.com/ 2>&1
  else
    echo "  无 curl，用 php 测"
    php -r "
      \$c = @file_get_contents(\"https://qn-hscdn2.moyoung.com/\", false, stream_context_create([\"http\"=>[\"timeout\"=>8,\"ignore_errors\"=>true]]));
      echo \"  php file_get_contents: \" . (\$c === false ? \"FAIL\" : \"OK len=\" . strlen(\$c)) . \"\n\";
    " 2>&1
  fi
  echo "--- DNS ---"
  getent hosts qn-hscdn2.moyoung.com 2>/dev/null || echo "  容器内解析失败"
  echo "--- NO_PROXY 设置 ---"
  env | grep -i no_proxy
'

echo
echo "########## 4. 从页面 HTML 找真实图片 URL ##########"
# 找待选表盘页面正确的路由
for path in "/admin/faces" "/admin/face" "/admin/faces?face_type=0"; do
  echo "--- 试 $path ---"
  code=$(curl -s -m 8 -o /tmp/t.html -w '%{http_code}' -H "Host: 10.0.10.14:19999" "http://127.0.0.1:19999$path" 2>/dev/null)
  echo "  http=$code size=$(stat -c %s /tmp/t.html 2>/dev/null)"
  if [ "$code" = "200" ]; then
    echo "  --- 图片引用 ---"
    grep -oE 'https?://[^"'"'"' ]*\.(jpg|jpeg|png|gif|webp)[^"'"'"' ]*' /tmp/t.html 2>/dev/null | head -5
    grep -oE 'src="[^"]*"' /tmp/t.html 2>/dev/null | grep -v '\.js\|\.css' | head -5
    break
  fi
done

echo
echo "########## 5. 对比：宝塔那边（现网）怎么配的 ##########"
echo "--- 现网 .env ---"
grep -iE "cdn|qiniu|qn-|ALI_|DISK|URL" /www/wwwroot/vega-server/.env 2>/dev/null | head -10

echo
echo "########## 6. 两者 .env 的关键差异 ##########"
echo "--- 现网 ---"
grep -E "^(APP_URL|FILESYSTEM_DRIVER|JENKINS_DISK|ALI_CDN|QINIU)" /www/wwwroot/vega-server/.env 2>/dev/null
echo "--- 新容器 ---"
grep -E "^(APP_URL|FILESYSTEM_DRIVER|JENKINS_DISK|ALI_CDN|QINIU)" $STACK/.env 2>/dev/null
'''

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

sftp = c.open_sftp()
with sftp.file('/tmp/dcdn.sh', 'w') as f:
    f.write(diag)
sftp.close()
c.exec_command('docker cp /tmp/dcdn.sh jenkins:/tmp/dcdn.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  /tmp/dcdn.sh deploy@10.0.10.14:/tmp/dcdn.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \
  deploy@10.0.10.14 "bash /tmp/dcdn.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/dcdndrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/dcdndrv.sh jenkins:/tmp/dcdndrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/dcdndrv.sh', timeout=400)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
