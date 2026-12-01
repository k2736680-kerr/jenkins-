FROM moyoung-cn-guangzhou.cr.volces.com/service/php-runtime:8.5-fpm-nginx-arm64

COPY . .

RUN mkdir -p \
        storage/framework/cache/data \
        storage/framework/sessions \
        storage/framework/views \
        storage/logs \
        storage/app/public \
        bootstrap/cache \
    && ln -sfn ../storage/app/public public/storage
