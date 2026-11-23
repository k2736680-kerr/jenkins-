import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

# 先在 155 本地测 CDN（155 网络好，判断 CDN 本身是否可用）
cmd = r'''
echo "########## 155 直接测 CDN 图片 ##########"
for p in "images/97c06a701d0be64ef3f9fb8f325d57d1.png" "face-preview/08b3f46211707b3c0ce1226ccb960a59.png"; do
  url="https://qn-hscdn2.moyoung.com/$p"
  echo "--- $p ---"
  curl -s -m 10 -o /dev/null -w "  http=%{http_code} size=%{size_download} type=%{content_type}\n" "$url" 2>&1
done
'''

_, o, _ = c.exec_command(cmd, timeout=120)
print(o.read().decode('utf-8', 'replace'))
c.close()
