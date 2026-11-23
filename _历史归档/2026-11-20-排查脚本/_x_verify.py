import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(c, cmd, t=180):
    _, out, err = c.exec_command(cmd, timeout=t)
    return out.read().decode('utf-8', 'replace'), err.read().decode('utf-8', 'replace')

c = mk('10.0.33.68', 'admin', '5555')
o, e = run(c, r'''
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker
REG=moyoung-ap-southeast-1.cr.volces.com/service

echo "=== A. php-build 容器是什么平台的镜像 ==="
$D inspect php-build --format 'container_platform={{.Platform}} image={{.Image}}' 2>&1
CID=$($D inspect php-build --format '{{.Image}}' 2>/dev/null)
$D inspect "$CID" --format 'base_image_arch={{.Architecture}} os={{.Os}}' 2>&1
$D inspect php:8.2-fpm --format 'php82fpm_local_arch={{.Architecture}}' 2>&1

echo
echo "=== B. 已推送镜像里 php-fpm 的 ELF 头（决定性证据）==="
echo "  aarch64 = b8 00 ; x86_64 = 3e 00"
$D run --rm --entrypoint sh $REG/php-runtime:8.2-fpm-arm64 -c '
echo "-- /usr/local/sbin/php-fpm --"
head -c 20 /usr/local/sbin/php-fpm | od -An -tx1
echo "-- /usr/local/bin/php --"
head -c 20 /usr/local/bin/php | od -An -tx1
echo "-- /bin/bash --"
head -c 20 /bin/bash | od -An -tx1
echo "-- uname -m --"
uname -m
' 2>&1 | tail -12

echo
echo "=== C. 它到底是哪个基础镜像 commit 来的 ==="
$D history $REG/php-runtime:8.2-fpm-arm64 --no-trunc --format '{{.ID}} | {{.Size}} | {{.CreatedBy}}' 2>&1 | head -4

echo
echo "=== D. 现在正在跑的构建用的是哪个 Dockerfile（和定稿比对）==="
diff <(cat ~/php-runtime-test/Dockerfile) <(cat /tmp/php-runtime.Dockerfile) >/dev/null 2>&1 && echo "SAME as uploaded" || echo "DIFFERS"
grep -n "nginx\|libpq-dev\|APT_MIRROR\|TZ=" ~/php-runtime-test/Dockerfile | head -10

echo
echo "=== E. 构建进度 ==="
date '+now=%H:%M:%S'
tail -2 ~/php-runtime-test/build.log
grep -E '^#[0-9]+ (DONE|ERROR)' ~/php-runtime-test/build.log | tail -6
''', 300)
print(o)
if e.strip(): print('[stderr]', e[:800])
c.close()