import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
cd /home/kerr/vega-build || exit 1

echo "########## 1. 这个仓对应哪个分支/提交 ##########"
git log -1 --format='%H %s'
git branch -a 2>/dev/null | head -5
echo "--- 远程 ---"
git remote -v | head -2

echo
echo "########## 2. vendor 里的实际版本（这就是线上在用的）##########"
echo "--- vendor 存在吗 ---"
if [ -d vendor ]; then
  echo "  vendor 目录: $(du -sh vendor | cut -f1)"
  echo
  echo "--- symfony/css-selector 实际版本 ---"
  if [ -f vendor/symfony/css-selector/composer.json ]; then
    python3 -c "
import json
d=json.load(open('vendor/symfony/css-selector/composer.json'))
print('  name   :', d.get('name'))
print('  require:', d.get('require'))
" 2>&1
  else
    echo "  未安装"
  fi
  echo
  echo "--- composer.lock 里记录的版本 ---"
  python3 -c "
import json
d=json.load(open('vendor/composer/installed.json'))
pkgs = d.get('packages', d) if isinstance(d, dict) else d
for p in pkgs:
    if 'css-selector' in p['name'] or 'css-to-inline' in p['name']:
        print(f\"  {p['name']} = {p['version']}\")
" 2>&1
else
  echo "  无 vendor 目录"
fi

echo
echo "########## 3. 线上跑的镜像里是什么版本 ##########"
docker images --format '{{.Repository}}:{{.Tag}}' | grep vega-server | head -5
echo "--- 逐个看能不能读到 vendor/composer/installed.json ---"
for img in $(docker images --format '{{.Repository}}:{{.Tag}}' | grep vega-server | head -3); do
  echo "  === $img ==="
  docker run --rm --platform linux/arm64 --entrypoint sh "$img" -c '
    if [ -f /var/www/html/vendor/composer/installed.json ]; then
      php -r "
        \$d = json_decode(file_get_contents(\"/var/www/html/vendor/composer/installed.json\"), true);
        \$pkgs = isset(\$d[\"packages\"]) ? \$d[\"packages\"] : \$d;
        foreach (\$pkgs as \$p) {
          if (strpos(\$p[\"name\"], \"css-selector\") !== false || strpos(\$p[\"name\"], \"css-to-inline\") !== false) {
            echo \"    \" . \$p[\"name\"] . \" = \" . \$p[\"version\"] . \"\\n\";
          }
        }
      " 2>&1
      echo "    --- PHP 版本 ---"
      php -v 2>/dev/null | head -1
    else
      echo "    无 vendor"
    fi
  ' 2>&1
done
'''

_, out, err = c.exec_command(cmd, timeout=400)
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:400])
c.close()
