import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 1. 155 宿主机 PHP 版本（vendor 是在这装的）##########"
php -v 2>/dev/null | head -1 || echo "宿主机无 php"
which php 2>/dev/null

echo
echo "########## 2. 项目 composer.json 的 php 约束 ##########"
python3 -c "
import json
d = json.load(open('composer.json'))
print('  require.php =', d.get('require',{}).get('php'))
"

echo
echo "########## 3. 正式服线上镜像里的 PHP 版本和 vendor 版本 ##########"
docker exec jenkins sh -c '
timeout 60 ssh -i /tmp/prodkey -o BatchMode=yes -o StrictHostKeyChecking=no \
  -o IdentitiesOnly=yes -o ConnectTimeout=8 deploy@10.0.10.14 "
export XDG_RUNTIME_DIR=/run/user/\$(id -u)
export DOCKER_HOST=unix:///run/user/\$(id -u)/docker.sock

echo 当前正式服有没有 vega 镜像
docker images --format \"{{.Repository}}:{{.Tag}}\" | grep vega || echo NONE

echo
echo 121 旧镜像（昨晚部署用的，已删除，从仓库找）
docker images --format \"{{.Repository}}:{{.Tag}} | {{.Size}}\" | head -10
" 2>&1 | tail -12'

echo
echo "########## 4. 125 看测试服 214 的 PHP 版本（如果通）##########"
docker exec jenkins sh -c '
timeout 20 ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o ConnectTimeout=6 \
  deploy@10.0.80.214 "docker exec develoment php -v 2>/dev/null | head -1" 2>&1 | tail -2'

echo
echo "########## 5. 关键：从 git 历史看 lock 是什么时候变成 v8.1.0 的 ##########"
git log --all --oneline -- composer.lock 2>/dev/null | head -5
echo "--- 当前 lock 里 symfony 相关包 ---"
python3 - <<'PY'
import json
d = json.load(open('composer.lock'))
print(f"  lock 文件生成时间: {d.get('content-hash','?')[:16]}")
print(f"  platform: {d.get('platform',{})}")
print(f"  platform-overrides: {d.get('platform-overrides',{})}")
print()
print("  所有 symfony 包版本:")
for key in ('packages','packages-dev'):
    for p in d.get(key,[]):
        if p['name'].startswith('symfony/'):
            php = p.get('require',{}).get('php','-')
            print(f"    {p['name']:40} {p['version']:12} php:{php}")
PY
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()
