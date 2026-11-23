#!/bin/bash
export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
D=/opt/homebrew/bin/docker

echo "===== 1. 装 composer ====="
$D exec php-build bash -c '
if ! command -v composer >/dev/null 2>&1; then
  curl -fsSL https://getcomposer.org/installer | php -- --install-dir=/usr/local/bin --filename=composer
fi
composer --version 2>&1 | head -1
' 2>&1 | tail -3

echo
echo "===== 2. 清理编译残留（减小镜像）====="
$D exec php-build bash -c '
apt-get clean >/dev/null 2>&1 || true
rm -rf /var/lib/apt/lists/* /tmp/pear /tmp/*.log /tmp/*.tgz 2>/dev/null || true
echo "清理完成"
du -sh /usr/local/lib/php/extensions 2>/dev/null
' 2>&1 | tail -3

echo
echo "===== 3. 最终扩展确认 ====="
$D exec php-build bash -c 'php -m | grep -E "^(grpc|redis|imagick|zip|intl|gd|bcmath|soap|pdo_mysql|pdo_pgsql|opcache)$" | tr "\n" " "; echo; php -v | head -1' 2>&1 | tail -3

echo
echo "===== 4. commit 成基础镜像 ====="
$D commit \
  --change 'WORKDIR /var/www/html' \
  --change 'EXPOSE 9000' \
  --change 'CMD ["php-fpm", "-F"]' \
  php-build moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64

echo
echo "===== 5. 结果 ====="
$D images --format '{{.Repository}}:{{.Tag}} {{.Size}}' | grep php-runtime
$D inspect -f 'arch={{.Architecture}} cmd={{json .Config.Cmd}}' \
  moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64
