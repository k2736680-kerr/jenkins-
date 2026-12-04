# php-runtime:8.5-fpm-nginx-jre17-{amd64,arm64}
# 基于 php-runtime:8.5-fpm-nginx-${TARGETARCH}（Debian 13 trixie），补 openjdk-17-jre-headless。
# 原因：trixie 源里没有 openjdk-17；spica 的业务 Dockerfile 要 apt-get install openjdk-17-jre-headless（aapt / walle 用）。
# 做法：加 Debian 12 bookworm 源，只给 openjdk-17 相关包开高优先级，其它包仍用 trixie。
#       bookworm 源留在镜像里，业务 Dockerfile 再执行 apt-get install openjdk-17-jre-headless 会显示已是最新。
#
# 构建示例（worker，原生 amd64）：
#   REG=moyoung-cn-guangzhou.cr.volces.com/service/php-runtime
#   docker buildx build --platform linux/amd64 \
#     -f resources/php-runtime/8.5-fpm-nginx-jre17.Dockerfile \
#     --build-arg TARGETARCH=amd64 \
#     -t $REG:8.5-fpm-nginx-jre17-amd64 --push .

ARG TARGETARCH
FROM moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-${TARGETARCH}

RUN set -eux; \
    echo 'Acquire::Retries "5";' > /etc/apt/apt.conf.d/80-retries; \
    printf '%s\n' \
      'Types: deb' \
      'URIs: http://deb.debian.org/debian' \
      'Suites: bookworm bookworm-updates' \
      'Components: main' \
      'Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg' \
      '' \
      'Types: deb' \
      'URIs: http://deb.debian.org/debian-security' \
      'Suites: bookworm-security' \
      'Components: main' \
      'Signed-By: /usr/share/keyrings/debian-archive-keyring.gpg' \
      > /etc/apt/sources.list.d/bookworm-jre17.sources; \
    printf '%s\n' \
      'Package: *' \
      'Pin: release n=bookworm' \
      'Pin-Priority: 100' \
      '' \
      'Package: openjdk-17-jre-headless openjdk-17-jre openjdk-17-jdk-headless' \
      'Pin: release n=bookworm' \
      'Pin-Priority: 990' \
      > /etc/apt/preferences.d/bookworm-jre17.pref; \
    mkdir -p /usr/share/man/man1; \
    apt-get update; \
    apt-get install -y --no-install-recommends openjdk-17-jre-headless; \
    rm -rf /var/lib/apt/lists/*; \
    java -version 2>&1 | head -1 | grep -q '"17\.'
