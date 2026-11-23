import sys, threading, paramiko
sys.stdout.reconfigure(encoding='utf-8')

REG = "moyoung-ap-southeast-1.cr.volces.com/service"
IMG = f"{REG}/php-runtime:8.2-fpm-arm64"

MAC_CMD = r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
echo "=== 1. php-runtime 镜像清单 ==="
$D images --format '{{.Repository}}:{{.Tag}}  {{.ID}}  {{.Size}}  {{.CreatedSince}}' | grep -i php-runtime || echo NONE

echo
echo "=== 2. 目标镜像 inspect ==="
$D inspect -f 'arch={{.Architecture}} os={{.Os}} cmd={{json .Config.Cmd}} entrypoint={{json .Config.Entrypoint}} workdir={{.Config.WorkingDir}} size={{.Size}}' IMGX 2>&1

echo
echo "=== 3. 镜像内实查（扩展/nginx/composer/时区/代理残留）==="
$D run --rm --entrypoint sh IMGX -c '
echo "-- php --"; php -v | head -1
echo "-- ext --"; php -m | grep -iE "^(bcmath|gd|intl|opcache|pdo_mysql|pdo_pgsql|soap|zip|redis|grpc|imagick)$" | tr "\n" " "; echo
echo "-- opcache(Zend) --"; php -m | grep -i opcache
echo "-- composer --"; composer --version 2>&1 | head -1
echo "-- nginx --"; nginx -v 2>&1
echo "-- fpm conf --"; ls /usr/local/etc/php-fpm.d/ 2>&1
echo "-- 代理残留 --"; ls /etc/apt/apt.conf.d/ | tr "\n" " "; echo; cat /etc/apt/apt.conf.d/99proxy 2>/dev/null || echo "no 99proxy"
echo "-- 默认站点 --"; ls /etc/nginx/sites-enabled/ 2>/dev/null || echo "sites-enabled 不存在"
echo "-- 时区 --"; date; cat /etc/timezone 2>/dev/null
echo "-- 用户 --"; id
echo "-- 工作目录 --"; pwd
' 2>&1 | tail -40

echo
echo "=== 4. 还有 php-build 容器吗 ==="
$D ps -a --format '{{.Names}} | {{.Status}} | {{.Image}}' | grep -i php-build || echo NO_PHP_BUILD

echo
echo "=== 5. 仓库里该 tag 的 manifest ==="
$D manifest inspect IMGX 2>&1 | head -20

echo
echo "=== 6. 磁盘 ==="
df -h / /Users 2>/dev/null | tail -3
'''

C155_CMD = r'''
echo "=== 1. 架构 / docker ==="
uname -m; docker version --format '{{.Server.Version}}' 2>&1; docker buildx version 2>&1 | head -1

echo
echo "=== 2. 本机 php-runtime 镜像 ==="
docker images --format '{{.Repository}}:{{.Tag}}  {{.ID}}  {{.Size}}' | grep -iE 'php-runtime|php.*8\.2' || echo NONE

echo
echo "=== 3. 仓库连通 & 登录态 ==="
timeout 15 curl -s -o /dev/null -w "registry=%{http_code}\n" https://moyoung-ap-southeast-1.cr.volces.com/v2/ 2>&1
grep -o 'moyoung-ap-southeast-1[^"]*' ~/.docker/config.json 2>/dev/null | head -2 || echo "no docker config"

echo
echo "=== 4. 现有构建目录 ==="
ls -d /home/kerr/vega-build /home/kerr/php-runtime* 2>/dev/null || echo NO_BUILD_DIR

echo
echo "=== 5. 磁盘 ==="
df -h / /data 2>/dev/null | tail -3
'''

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def probe(title, host, user, pw, cmd, t=180):
    print('#' * 70)
    print(f'# {title}  ({host})')
    print('#' * 70)
    try:
        c = mk(host, user, pw)
        _, out, err = c.exec_command(cmd.replace('IMGX', IMG), timeout=t)
        print(out.read().decode('utf-8', 'replace'))
        e = err.read().decode('utf-8', 'replace')
        if e.strip():
            print('[stderr]', e[:800])
        c.close()
    except Exception as ex:
        print('FAIL:', type(ex).__name__, ex)
    print()

threads = [
    threading.Thread(target=probe, args=('mac-arm64 10.0.33.68', '10.0.33.68', 'admin', '5555', MAC_CMD, 240)),
    threading.Thread(target=probe, args=('155 主控', '10.0.30.155', 'kerr', 'hdfs@100.com', C155_CMD, 120)),
]
for t in threads: t.start()
for t in threads: t.join()
