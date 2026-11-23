// 汇总 PHP CI 配置。调用参数优先，其次环境变量，最后用公共默认检查项。
//
// 默认检查项（phpPipeline / phpCdPipeline 共用）：
//   1. composer install
//   2. composer audit          依赖漏洞
//   3. php -l                  语法（app/src/routes/config/database）
//   4. phpunit                 优先 Unit suite，否则全量
//   5. 静态分析（可选）         有 analyse 脚本 / phpstan / psalm 才跑

def call(Map cfg = [:]) {
    def image = firstText(cfg.image, env.PHP_IMAGE, 'composer:2')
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
# 用自带工具的运行镜像跑 CI（phpCdPipeline 会优先复用上一次构建的镜像）。
# 只有确实缺工具时才装，并加超时，避免整条流水线被 apt 拖死。
if [ ! -x /usr/bin/composer ] && ! command -v composer >/dev/null 2>&1; then
  echo "== CI bootstrap composer =="
  curl -fsSL --max-time 60 https://getcomposer.org/installer | php -- --install-dir=/usr/local/bin --filename=composer
fi
if ! php -m | grep -qi '^zip\$'; then
  echo "== CI zip missing =="
  if [ -f /usr/local/bin/docker-php-ext-install ]; then
    export DEBIAN_FRONTEND=noninteractive
    # 只在装了 apt 的镜像里尝试；apt 不读环境变量，必须写配置或用 -o
    if command -v apt-get >/dev/null 2>&1; then
      PROXY_OPT=""
      if [ -n "\${HTTP_PROXY:-}" ]; then PROXY_OPT="-o Acquire::http::Proxy=\$HTTP_PROXY"; fi
      timeout 120 apt-get \$PROXY_OPT update -qq || true
      timeout 180 apt-get \$PROXY_OPT install -y -qq --no-install-recommends libzip-dev >/dev/null || true
      timeout 120 apt-get \$PROXY_OPT install -y -qq --no-install-recommends unzip git >/dev/null || true
    fi
    timeout 120 docker-php-ext-install zip >/dev/null || true
  fi
fi
if ! php -m | grep -qi '^zip\$'; then
  echo "WARN: ext-zip 仍不可用；若安装成功这会被安装步骤补上"
fi
# Jenkins 工作区属主不是容器里的 root，不放开的话 composer 脚本会因 git 拒绝仓库而失败
git config --global --add safe.directory "\$(pwd)" || true
git config --global --add safe.directory /src || true
php -v
composer -V
echo "== CI composer install =="
composer install --no-interaction --prefer-dist --no-progress${ignoreFlags}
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
