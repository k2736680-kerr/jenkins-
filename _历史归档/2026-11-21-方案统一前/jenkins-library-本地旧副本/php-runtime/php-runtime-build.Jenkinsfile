// Jenkins 任务 php-runtime-build 的流水线脚本
// 用法：Jenkins -> php-runtime-build -> 配置 -> Pipeline Script，整段替换后保存，再点「立即构建」。
// 作用：在 worker-03（x86）原生构建 php-runtime:8.5-fpm-amd64，
//       再和已有的 8.5-fpm-arm64 合成多架构标签 php-runtime:8.5-fpm。
// 2026-11-21 第 1 次构建失败：经 155 代理拉 deb.debian.org 返回 502。本版改用阿里云 apt 源，并给 pecl/composer 加重试。
pipeline {
  agent { label 'worker-03' }
  options { timeout(time: 150, unit: 'MINUTES'); timestamps() }
  stages {
    stage('php-runtime 8.5 amd64') {
      steps {
        writeFile file: 'Dockerfile', text: '''FROM docker.m.daocloud.io/library/php:8.5.12-fpm
RUN set -eux; sed -i 's#http://deb.debian.org#http://mirrors.aliyun.com#g' /etc/apt/sources.list.d/debian.sources; echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries; apt-get update; apt-get install -y --no-install-recommends git unzip libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev libfreetype6-dev libmagickwand-dev libxml2-dev libpq-dev libwebp-dev; rm -rf /var/lib/apt/lists/*
RUN set -eux; docker-php-ext-configure gd --with-freetype --with-jpeg --with-webp; docker-php-ext-install -j"$(nproc)" bcmath gd intl pcntl pdo_mysql pdo_pgsql sockets soap zip
RUN set -eux; for i in 1 2 3; do pecl install redis-6.3.0 && break; sleep 5; done; for i in 1 2 3; do pecl install grpc-1.85.0 && break; sleep 5; done; docker-php-ext-enable redis grpc; rm -rf /tmp/pear /tmp/*.tgz
RUN set -eux; cd /tmp; for i in 1 2 3; do pecl download imagick-3.8.1 && break; sleep 5; done; tar -xzf imagick-3.8.1.tgz; cd imagick-3.8.1; touch Imagick_arginfo.h ImagickDraw_arginfo.h ImagickKernel_arginfo.h ImagickPixel_arginfo.h ImagickPixelIterator_arginfo.h; phpize; ./configure; make -j"$(nproc)"; make install; docker-php-ext-enable imagick; cd /; rm -rf /tmp/imagick-3.8.1 /tmp/imagick-3.8.1.tgz
RUN set -eux; curl -fsSL --retry 3 https://getcomposer.org/installer -o /tmp/ci.php; php /tmp/ci.php --install-dir=/usr/local/bin --filename=composer; rm -f /tmp/ci.php; composer --version
RUN set -eux; for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql pcntl sockets; do php -m | grep -qi "^${ext}$" || { echo "ERROR: missing ${ext}"; exit 1; }; done; php -m | grep -qi opcache; php -v
WORKDIR /var/www/html
EXPOSE 9000
CMD ["php-fpm", "--nodaemonize"]
'''
        withCredentials([usernamePassword(credentialsId: 'volcengine-registry', usernameVariable: 'RU', passwordVariable: 'RP')]) {
          sh '''
set -eu
R=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime
echo "$RP" | docker login moyoung-cn-guangzhou.cr.volces.com -u "$RU" --password-stdin
set -x
uname -m
docker build --network=host --build-arg HTTP_PROXY="${HTTP_PROXY:-}" --build-arg HTTPS_PROXY="${HTTPS_PROXY:-}" --build-arg http_proxy="${HTTP_PROXY:-}" --build-arg https_proxy="${HTTPS_PROXY:-}" --build-arg NO_PROXY="${NO_PROXY:-}" --build-arg no_proxy="${NO_PROXY:-}" -t $R:8.5-fpm-amd64 .
docker run --rm $R:8.5-fpm-amd64 php -m | grep -iE "^(grpc|imagick|redis)$"
docker push $R:8.5-fpm-amd64
docker manifest rm $R:8.5-fpm 2>/dev/null || true
docker manifest create $R:8.5-fpm $R:8.5-fpm-amd64 $R:8.5-fpm-arm64
docker manifest push $R:8.5-fpm
docker manifest inspect $R:8.5-fpm | grep '"architecture"'
'''
        }
      }
    }
  }
}
