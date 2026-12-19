// 汇总 PHP CI 配置。调用参数优先，其次环境变量，最后用公共默认检查项。
// 依赖源全部走国内：packagist -> mirrors.aliyun.com，composer 安装包 -> 同一镜像的 composer.phar。
//
// 默认检查项（phpPipeline / phpCdPipeline 共用）：
//   1. composer install
//   2. composer audit          依赖漏洞
//   3. php -l                  语法（app/src/routes/config/database）
//   4. phpunit                 优先 Unit suite，否则全量
//   5. 静态分析（可选）         有 analyse 脚本 / phpstan / psalm 才跑

def call(Map cfg = [:]) {
    // 默认 CI 镜像：composer:2 + pdo_mysql（resources/php-ci/Dockerfile），在广州仓库，免得每次现装扩展
    def image = firstText(cfg.image, env.PHP_IMAGE, 'moyoung-cn-guangzhou.cr.volces.com/service/php-ci:composer2-r1-amd64')
    def testCmd = firstText(cfg.testCmd, env.TEST_CMD, defaultPhpCiCmd(cfg))
    def extra = com.company.JenkinsUtils.mergeEnv(cfg.env instanceof Map ? cfg.env : null)
    return [image: image, testCmd: testCmd, env: extra]
}

def defaultPhpCiCmd(Map cfg = [:]) {
    def ignore = (cfg.composerIgnorePlatformReqs ?: '').toString().trim()
    def ignoreFlags = ''
    if (ignore == '*' || ignore.equalsIgnoreCase('all') || ignore.equalsIgnoreCase('true')) {
        // 运行时 PHP 主版本由镜像锁定；lock 声明的 php/ext 平台约束在 CI 里忽略
        ignoreFlags = ' --ignore-platform-reqs'
    } else if (ignore) {
        ignore.split(/[,\s]+/).findAll { it }.each { req ->
            ignoreFlags += " --ignore-platform-req=${req}"
        }
    }
    // true：有漏洞就失败。warn：照跑并打印，不拦住发布。false：跳过。
    def auditMode = (cfg.composerAudit == null ? 'true' : cfg.composerAudit).toString().trim().toLowerCase()
    def auditBlock
    if (auditMode in ['false', '0', 'skip', 'off']) {
        auditBlock = '''echo "== CI composer audit skipped (composerAudit=false) =="'''
    } else if (auditMode in ['warn', 'report']) {
        auditBlock = '''echo "== CI composer audit (warn, does not fail the build) =="
set +e
composer audit --no-interaction
echo "AUDIT_EXIT:\$?"
set -e'''
    } else {
        auditBlock = '''echo "== CI composer audit =="
composer audit --no-interaction'''
    }
    def platformCheck = ignoreFlags
        ? 'export COMPOSER_DISABLE_PLATFORM_CHECK=1'
        : 'true'
    return """
set -euo pipefail
# 必须在 composer 之前。post-autoload-dump 会立刻执行 PHP，
# 锁文件里的平台检查会误报需要 8.4，而运行时就是 8.2。
${platformCheck}
# 不要在这里 apt-get：这批 worker 访问软件源很慢，经常卡十几分钟。
# CI 用 composer 官方镜像 + 国内源，不依赖业务镜像里的扩展。
# 只有确实缺工具时才装，并加超时，避免整条流水线被 apt 拖死。
# 依赖源走阿里云镜像：packagist.org 在这批机器上会卡在 Downloading 不动。
export COMPOSER_HOME="\${COMPOSER_HOME:-/tmp/composer-home-ci}"
mkdir -p "\$COMPOSER_HOME"
if command -v composer >/dev/null 2>&1; then
  composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/ || true
  composer config -g github-protocols https || true
  composer config -g process-timeout 900 || true
fi
# lock 若烧进腾讯云 dist URL，composer(PHP curl) 常走 HTTP/2 得 567；HTTP/1.1 预取到工作区 file://
if grep -q 'mirrors.cloud.tencent.com/repository/composer' composer.lock 2>/dev/null; then
  echo "== CI composer.lock: 腾讯云 dist 改 HTTP/1.1 预取 =="
  cp -p composer.lock /tmp/ci-composer.lock.tencent.bak
  if [ -f .ci/composer-prefetch-tencent.php ]; then
    mkdir -p .composer-dists-prefetch
    php .ci/composer-prefetch-tencent.php composer.lock "\$(pwd)/.composer-dists-prefetch" "file://\$(pwd)/.composer-dists-prefetch"
  else
    echo "WARN: missing .ci/composer-prefetch-tencent.php，跳过预取"
  fi
fi
# lock 里 dev-master 的 dist 在 api.github.com，国内直连会卡；临时改走 GitHub 代理，装完还原
if grep -q 'https://api.github.com/repos/' composer.lock 2>/dev/null; then
  for p in https://gh-proxy.com/ https://ghfast.top/; do
    if curl -fsS -o /dev/null -m 8 "\${p}https://api.github.com/repos/kosinix/grafika/zipball/211f61f" 2>/dev/null; then
      cp -p composer.lock /tmp/ci-composer.lock.bak
      sed -i "s|https://api.github.com/|\${p}https://api.github.com/|g; s|https://github.com/|\${p}https://github.com/|g" composer.lock
      echo "== CI composer.lock: GitHub 包改走 \${p} =="
      break
    fi
  done
fi
if [ ! -x /usr/bin/composer ] && ! command -v composer >/dev/null 2>&1; then
  echo "== CI bootstrap composer =="
  curl -fsSL --max-time 120 https://mirrors.aliyun.com/composer/composer.phar -o /usr/local/bin/composer \
    && chmod +x /usr/local/bin/composer
fi
if ! php -m | grep -qi '^zip\$'; then
  echo "== CI zip missing =="
  if [ -f /usr/local/bin/docker-php-ext-install ]; then
    export DEBIAN_FRONTEND=noninteractive
    # 只在装了 apt 的镜像里尝试；apt 不读环境变量，必须写配置或用 -o
    if command -v apt-get >/dev/null 2>&1; then
      # 换国内 apt 源，避免 archive.ubuntu.com / deb.debian.org 超时
      if [ -f /etc/apt/sources.list ]; then
        sed -i 's|http://deb.debian.org|https://mirrors.aliyun.com|g; s|http://archive.ubuntu.com|https://mirrors.aliyun.com|g; s|http://security.ubuntu.com|https://mirrors.aliyun.com|g' /etc/apt/sources.list || true
      fi
      for f in /etc/apt/sources.list.d/*.sources; do
        [ -f "\$f" ] || continue
        sed -i 's|http://deb.debian.org|https://mirrors.aliyun.com|g; s|http://archive.ubuntu.com|https://mirrors.aliyun.com|g' "\$f" || true
      done
      timeout 120 apt-get update -qq || true
      timeout 180 apt-get install -y -qq --no-install-recommends libzip-dev >/dev/null || true
      timeout 120 apt-get install -y -qq --no-install-recommends unzip git >/dev/null || true
    fi
    timeout 120 docker-php-ext-install zip >/dev/null || true
  fi
fi
if ! php -m | grep -qi '^zip\$'; then
  echo "WARN: ext-zip 仍不可用；若安装成功这会被安装步骤补上"
fi
# Laravel 的 config/database.php 常引用 PDO::MYSQL_ATTR_SSL_CA：CI 镜像缺 pdo_mysql 时 package:discover 直接失败
if ! php -m | grep -qi '^pdo_mysql\$'; then
  echo "== CI pdo_mysql missing, install =="
  if [ -f /usr/local/bin/docker-php-ext-install ]; then
    # alpine 编译依赖走 apk，默认 dl-cdn 在国外，偶发卡几分钟；换阿里云
    [ -f /etc/apk/repositories ] && sed -i 's#dl-cdn.alpinelinux.org#mirrors.aliyun.com#g' /etc/apk/repositories || true
    timeout 300 docker-php-ext-install pdo_mysql >/dev/null || true
  fi
  php -m | grep -qi '^pdo_mysql\$' || echo "WARN: ext-pdo_mysql 仍不可用"
fi
# Jenkins 工作区属主不是容器里的 root，不放开的话 composer 脚本会因 git 拒绝仓库而失败
git config --global --add safe.directory "\$(pwd)" || true
git config --global --add safe.directory /src || true
php -v
composer -V
echo "== CI composer install =="
# 偶发卡在下载（无输出、不退出）：每次最多 10 分钟，失败重试 3 次（composer 有缓存，重试很快）
ok=0; for i in 1 2 3; do timeout 600 composer install --no-interaction --prefer-dist --no-progress${ignoreFlags} && { ok=1; break; }; echo "composer install 第 \$i 次失败/超时，重试"; sleep 5; done
[ "\$ok" = 1 ] || { echo "composer install 3 次都失败"; exit 1; }
if [ -f /tmp/ci-composer.lock.bak ]; then mv /tmp/ci-composer.lock.bak composer.lock; echo "== CI composer.lock restored =="; fi
# dump-autoload 必须带同样的忽略参数，否则会重新触发平台检查并失败
composer dump-autoload -o${ignoreFlags}
${auditBlock}
echo "== CI php lint =="
dirs=""
for d in app src routes config database; do
  if [ -d "\$d" ]; then
    dirs="\$dirs \$d"
  fi
done
if [ -n "\$dirs" ]; then
  # shellcheck disable=SC2086
  find \$dirs -name "*.php" -print0 | xargs -0 -n80 -P4 php -l
else
  echo "no php dirs to lint, skip"
fi
echo "== CI phpunit =="
if [ ! -x vendor/bin/phpunit ]; then
  echo "vendor/bin/phpunit missing"; exit 1
fi
if [ -f phpunit.xml ] || [ -f phpunit.xml.dist ]; then
  if grep -q 'testsuite name="Unit"' phpunit.xml phpunit.xml.dist 2>/dev/null; then
    vendor/bin/phpunit --testsuite Unit --colors=never
  else
    vendor/bin/phpunit --colors=never
  fi
else
  vendor/bin/phpunit --colors=never
fi
echo "== CI static analysis =="
if composer run-script -l 2>/dev/null | grep -qE '[[:space:]]analyse[[:space:]]|[[:space:]]phpstan[[:space:]]'; then
  composer run-script --no-interaction analyse
elif [ -x vendor/bin/phpstan ]; then
  vendor/bin/phpstan analyse --no-progress
elif [ -x vendor/bin/psalm ]; then
  vendor/bin/psalm --no-cache
else
  echo "no phpstan/psalm/analyse script, skip"
fi
echo CI_OK
# 预取会改 lock 的 dist URL；还原后给后续 phpImageBuild 再用
if [ -f /tmp/ci-composer.lock.tencent.bak ]; then
  cp -p /tmp/ci-composer.lock.tencent.bak composer.lock
  echo "== CI composer.lock restored after tests =="
fi
""".trim()
}

def firstText(a, b = null, c = null) {
    for (def item : [a, b, c]) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}
