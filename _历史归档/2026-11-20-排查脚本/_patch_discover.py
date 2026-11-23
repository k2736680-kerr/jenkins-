# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Read current Dockerfile from container
out, _ = run(
    "docker exec jenkins cat "
    "/var/jenkins_home/jenkins-library-mirror/resources/vega-server/docker/8.5-fpm/Dockerfile"
)
src = out
old = (
    "RUN set -eux; \\\n"
    "    mkdir -p storage/framework/cache storage/framework/sessions \\\n"
    "             storage/framework/views storage/logs storage/app/public bootstrap/cache; \\\n"
    "    php artisan package:discover --ansi"
)
new = (
    "RUN set -eux; \\\n"
    "    mkdir -p storage/framework/cache storage/framework/sessions \\\n"
    "             storage/framework/views storage/logs storage/app/public bootstrap/cache; \\\n"
    "    # --no-dev 不含 Ignition；清掉上下文带入的 packages.php，避免 discover 加载开发包\n"
    "    rm -f bootstrap/cache/*.php; \\\n"
    "    php artisan package:discover --ansi"
)
if "rm -f bootstrap/cache/*.php" in src:
    print("already patched")
elif old not in src:
    print("OLD NOT FOUND")
    idx = src.find("package:discover")
    print(repr(src[idx - 200:idx + 80]))
    sys.exit(1)
else:
    src = src.replace(old, new, 1)
    sftp = c.open_sftp()
    with sftp.file("/tmp/Dockerfile.85.new", "w") as f:
        f.write(src)
    sftp.close()
    out, err = run(
        """
set -e
docker cp /tmp/Dockerfile.85.new jenkins:/tmp/Dockerfile.85.new
docker exec -u 0 jenkins bash -lc '
set -e
M=/var/jenkins_home/jenkins-library-mirror
cp /tmp/Dockerfile.85.new $M/resources/vega-server/docker/8.5-fpm/Dockerfile
cd $M
git config --global --add safe.directory $M || true
git add resources/vega-server/docker/8.5-fpm/Dockerfile
git -c user.email=ops@local -c user.name=ops commit -m "r18h: clear bootstrap cache before package:discover (no-dev)"
git log -1 --oneline
grep -n "rm -f bootstrap/cache" resources/vega-server/docker/8.5-fpm/Dockerfile
'
"""
    )
    print(out)
    print(err[:500])

# Also: force materialize to refresh root .dockerignore (business repo may have stale one)
out, _ = run(
    r"""docker exec jenkins bash -lc '
grep -n "fileExists..dockerignore" -A8 /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -20
'"""
)
print("materialize dockerignore logic:\n", out)
c.close()
