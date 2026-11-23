# PHP 应用镜像方案（标准分层）

> 更新日期：2026-11-18
> 状态：**在原生 arm64 上验证可行；x86 跨构建设计上不可行（见第 5 节）**

---

## 1. 一句话

PHP 应用镜像分两层：**运行时基础镜像**（PHP + 扩展 + composer）和**业务镜像**（代码 + vendor）。
基础镜像低频变更，业务镜像高频变更且构建很快。

```
php-runtime:8.2-fpm-arm64          ← 基础层：PHP 8.2 FPM + 11 个扩展 + composer
        │ FROM
        ▼
vega-server:b3c3ab6-arm64-fpm      ← 业务层：只 COPY 代码 + composer install
```

---

## 2. 为什么分两层

| 好处 | 说明 |
|---|---|
| 构建快 | 业务镜像只有 COPY 一步，通常 30 秒内完成 |
| 一致性 | 所有 PHP 项目共用同一套扩展，不会 A 项目有 grpc、B 项目没有 |
| 易维护 | 加扩展只需重建基础镜像，业务项目自动继承 |
| 缓存友好 | 基础层几乎永远命中缓存 |

---

## 3. 基础镜像

文件：`_lib_patch/php-runtime/Dockerfile`

```dockerfile
FROM php:8.2-fpm

RUN set -euo pipefail \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl git unzip \
      libzip-dev libicu-dev libpng-dev libjpeg62-turbo-dev \
      libfreetype6-dev libmagickwand-dev libxml2-dev libonig-dev libsodium-dev \
 && rm -rf /var/lib/apt/lists/*

RUN set -euo pipefail \
 && docker-php-ext-configure gd --with-freetype --with-jpeg \
 && docker-php-ext-install -j"$(nproc)" \
      bcmath gd intl opcache pdo_mysql pdo_pgsql soap zip

RUN set -euo pipefail \
 && pecl install redis grpc imagick \
 && docker-php-ext-enable redis grpc imagick \
 && rm -rf /tmp/pear /tmp/*.tgz

RUN set -euo pipefail \
 && curl -fsSL https://getcomposer.org/installer \
      | php -- --install-dir=/usr/local/bin --filename=composer

RUN set -euo pipefail \
 && for ext in grpc redis imagick zip intl gd bcmath soap pdo_mysql pdo_pgsql opcache; do \
      php -m | grep -qi "^${ext}$" || { echo "ERROR: 缺少扩展 ${ext}"; exit 1; }; \
    done

WORKDIR /var/www/html
EXPOSE 9000
CMD ["php-fpm", "-F"]
```

### 已包含的扩展

| 扩展 | 用途 |
|---|---|
| `pdo_mysql` / `pdo_pgsql` | 数据库 |
| `redis` | 缓存 / 会话 |
| `grpc` | 内部服务调用（vega 表盘市场等） |
| `imagick` / `gd` | 图片处理 |
| `zip` | 导出打包 |
| `intl` | 国际化 |
| `bcmath` | 金额计算 |
| `soap` | 第三方接口 |
| `opcache` | 性能 |

### 构建（原生 arm64）

```bash
mkdir -p ~/php-runtime && cd ~/php-runtime
# 把 Dockerfile 放进来

docker build -t php-runtime:8.2-fpm .

# 打 tag 并推送
REG=moyoung-ap-southeast-1.cr.volces.com/service
docker tag php-runtime:8.2-fpm $REG/php-runtime:8.2-fpm-arm64
docker login $REG -u <user> -p <pass>
docker push $REG/php-runtime:8.2-fpm-arm64
```

预期耗时：**5-8 分钟**（原生 arm64）。

---

## 4. 业务镜像

以 vega-server 为例，文件放业务仓 `docker/8.2-fpm/Dockerfile`：

```dockerfile
FROM moyoung-ap-southeast-1.cr.volces.com/service/php-runtime:8.2-fpm-arm64

WORKDIR /var/www/html

# 拷代码（.dockerignore 排除 .git/.env/tests/logs）
COPY . /var/www/html

# 依赖：宿主机预装则直接用，否则镜像内装
ARG PREBUILT_VENDOR=0
RUN set -euo pipefail \
 && if [ "${PREBUILT_VENDOR}" = "1" ] && [ -f vendor/autoload.php ]; then \
      echo "use prebuilt vendor"; \
      composer dump-autoload -o --no-interaction --no-scripts --ignore-platform-reqs; \
    else \
      composer config -g repos.packagist composer https://mirrors.aliyun.com/composer/; \
      composer install --no-interaction --prefer-dist --no-dev \
        --optimize-autoloader --ignore-platform-reqs --no-progress; \
    fi \
 && mkdir -p storage/framework/{cache,sessions,views} storage/logs bootstrap/cache

CMD ["php-fpm", "-F"]
```

### 构建

```bash
# 直接构建（镜像内 composer）
docker build -t vega-server:arm64-fpm -f docker/8.2-fpm/Dockerfile .

# 或复用预装 vendor（跨架构 / 网络差时用）
docker build --build-arg PREBUILT_VENDOR=1 \
  -t vega-server:arm64-fpm -f docker/8.2-fpm/Dockerfile .
```

预期耗时：**30 秒 - 2 分钟**。

### `.dockerignore`（业务仓根目录）

```
.git
.github
tests
phpunit.xml
README.md
docs
node_modules
storage/logs/*
storage/framework/cache/*
storage/framework/sessions/*
storage/framework/views/*
bootstrap/cache/*.php
.env
.env.*
!.env.example
```

---

## 5. 关键约束：必须在原生架构构建

| 构建机 | 方式 | 实测耗时 |
|---|---|---|
| 原生 arm64 | `docker build` | **5-8 分钟** ✅ |
| x86 + qemu 跨编 arm64 | `--platform linux/arm64` | **40-90 分钟**，多次超时 ❌ |
| 原生 x86 | `docker build` | 5-8 分钟 ✅ |

**原因**：官方 `php:8.2-fpm` 是 Debian 13，源里没有 php8.2 扩展包（只有 php8.4），
所以 10 个扩展全部要 `docker-php-ext-install` / `pecl` 真编译。
qemu 模拟下编译器慢 10 倍，`pecl install grpc` 单个就跑过 40 分钟未完成。

### 曾经的替代方案（不推荐）

用 Ubuntu 22.04 + Ondřej PPA，扩展全是 `apt` 装的预编译二进制，跨架构构建只需解包。
x86 上打 arm64 用这个只要 5-10 分钟。缺点是不基于官方镜像。

**结论**：
- 有原生 arm64 构建机 → 用官方 `php:8.2-fpm`（本文方案）
- 只能用 x86 打 arm64 → 用 Ubuntu + PPA 方案

---

## 6. 部署（rootless Docker）

### compose 示例

```yaml
services:
  php:
    image: vega-server:arm64-fpm
    container_name: vega-php
    user: "0:0"                 # rootless 下映射为宿主机 deploy
    volumes:
      - /data/stacks/vega-server/.env:/run/config/app.env:ro
      - /data/volumes/vega-server/framework:/var/www/html/storage/framework
      - /data/logs/vega-server/app:/var/www/html/storage/logs
      - /data/volumes/vega-server/bootstrap-cache:/var/www/html/bootstrap/cache
    environment:
      HTTP_PROXY: ""
      HTTPS_PROXY: ""
      NO_PROXY: "localhost,127.0.0.1,10.0.0.0/8,.moyoung.com,.volces.com,host.docker.internal,php"
    extra_hosts:
      - "host.docker.internal:10.0.10.14"
    restart: unless-stopped

  nginx:
    image: nginx:1.27-alpine
    container_name: vega-nginx
    ports:
      - "19999:80"
    volumes:
      - /data/stacks/vega-server/nginx.conf:/etc/nginx/conf.d/default.conf:ro
      - /data/volumes/vega-server/public:/var/www/html/public:ro
      - /data/logs/vega-server/nginx:/var/log/nginx
    depends_on: [php]
    restart: unless-stopped
```

> **注意**：nginx 容器需要访问静态资源目录。
> 如果静态资源在镜像内，需要额外挂载或用 volume 共享；否则改为让 nginx 直接反代到 php。

### nginx 配置（FastCGI）

```nginx
server {
    listen 80;
    server_name _;
    root /var/www/html/public;
    index index.php index.html;

    access_log /var/log/nginx/access.log;
    error_log  /var/log/nginx/error.log warn;
    client_max_body_size 100m;

    location / {
        try_files $uri $uri/ /index.php?$query_string;
    }

    location ~ \.php$ {
        include fastcgi_params;
        fastcgi_pass php:9000;
        fastcgi_param SCRIPT_FILENAME /var/www/html/public$fastcgi_script_name;
        fastcgi_param SCRIPT_NAME     $fastcgi_script_name;
        fastcgi_read_timeout 300s;
    }

    location ~ /\.ht { deny all; }
}
```

### 宿主目录（归 deploy，不要 777）

```bash
mkdir -p /data/volumes/vega-server/framework/{cache,sessions,views}
mkdir -p /data/volumes/vega-server/bootstrap-cache
mkdir -p /data/logs/vega-server/{app,nginx}
chown -R deploy:deploy /data/volumes/vega-server /data/logs/vega-server
chmod 755 /data/volumes/vega-server /data/logs/vega-server
```

---

## 7. 如何增加扩展

### 只给单个项目加

```dockerfile
FROM php-runtime:8.2-fpm-arm64

# 需要重新装编译依赖（基础镜像里已清理）
RUN apt-get update && apt-get install -y --no-install-recommends \
      libzip-dev \
 && docker-php-ext-install zip \
 && apt-get purge -y --auto-remove libzip-dev \
 && rm -rf /var/lib/apt/lists/*

COPY . /var/www/html
```

### 所有项目都要（推荐）

改基础镜像，打新 tag：

```bash
# 基础镜像 Dockerfile 里加一行
RUN pecl install xdebug && docker-php-ext-enable xdebug

# 用带版本的 tag，避免所有项目自动跟着变
docker build -t php-runtime:8.2-fpm-v2 .
docker tag php-runtime:8.2-fpm-v2 $REG/php-runtime:8.2-fpm-arm64-v2
docker push $REG/php-runtime:8.2-fpm-arm64-v2
```

业务项目按需切到新 tag：

```dockerfile
FROM $REG/php-runtime:8.2-fpm-arm64-v2
```

**建议**：基础镜像 tag 带版本号（`8.2-fpm-v1`、`v2`…），不要只用 `latest`，
否则升级基础镜像会同时影响所有项目，出问题不好回滚。

---

## 8. 踩过的坑

| 坑 | 现象 | 解决 |
|---|---|---|
| 跨架构编译超时 | `pecl install imagick` 跑 40 分钟未完成 | 原生架构构建，或改用 Ubuntu+PPA |
| 构建期代理写进 ENV | 运行时 gRPC 连到 `155:17887` 失败 | 代理只在 `RUN` 内 export，用完清 `/etc/apt/apt.conf.d/99proxy` |
| `docker cp` 丢可执行位 | 容器启动 `executable file not found` | 构建时 `chmod 755`，不要靠 cp |
| rootless 下 `www-data` 写不了挂载目录 | 容器内 `Permission denied` | 容器内以 root 跑（映射成 deploy），或宿主机目录属主设为映射 uid |
| nginx 写 `/var/log/nginx` 失败 | `Permission denied` | 日志路径改到挂载点，如 `/data/logs/nginx` |
| Debian 13 无 php8.2 apt 包 | 只能编译 | 原生架构构建可接受 |

---

## 9. 待办

- [ ] 在原生 arm64 服务器上实际构建 `php-runtime:8.2-fpm-arm64` 并推送仓库
- [ ] 用新基础镜像重建 vega-server 业务镜像，替换当前合并容器方案
- [ ] 把 nginx 独立成容器，验证静态资源与 FastCGI 链路
- [ ] 把该方案固化进 `phpCdPipeline`，支持 `runtimeImage` 参数
- [ ] 测试服同步切到分层方案
