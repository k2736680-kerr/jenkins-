# PHP CI 镜像：composer:2 + pdo_mysql（Laravel config/database.php 引用 PDO::MYSQL_ATTR_SSL_CA）。
# 只给 worker 上的 CI / vendor 准备用，不进业务镜像。worker 都是 amd64，只打 amd64。
# 构建：docker build -f php-ci.Dockerfile -t moyoung-cn-guangzhou.cr.volces.com/service/php-ci:composer2-r1-amd64 .
FROM docker.m.daocloud.io/library/composer:2

RUN sed -i 's#dl-cdn.alpinelinux.org#mirrors.aliyun.com#g' /etc/apk/repositories \
 && docker-php-ext-install pdo_mysql \
 && php -m | grep -qi '^pdo_mysql$' \
 && php -m | grep -qi '^zip$'
