import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.33.68', username='admin', password='5555', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
IMG=moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64

echo "########## 1. mac 上这个镜像的完整指纹 ##########"
docker images --digests "$IMG" 2>&1 | head -3

echo
echo "--- config digest（内容指纹）---"
docker inspect "$IMG" --format '{{.Id}}' 2>&1
echo "--- RepoDigests（来源证据）---"
docker inspect "$IMG" --format '{{json .RepoDigests}}' 2>&1
echo "--- 架构/创建时间 ---"
docker inspect "$IMG" --format 'Arch={{.Architecture}} Created={{.Created}}' 2>&1

echo
echo "########## 2. 对比：火山仓库的权威值 ##########"
echo "  仓库 manifest digest : sha256:a8cc4b2ed513addf4880f3900a45e63adef06db4d8b25e65425ebdc85fe09ede"
echo "  仓库 config  digest : sha256:bea40a2831bee81ed1f3936841de77cf27adea6ab60bbbcc3fe4b3a99d8d2709"

echo
echo "########## 3. 这个镜像在 mac 上是怎么来的 ##########"
echo "--- 最近是否 pull 过（看本地记录）---"
docker events --since 48h --until 1s --filter type=image 2>/dev/null | grep -i "php-runtime" | tail -5 || echo "无 event 记录"
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()