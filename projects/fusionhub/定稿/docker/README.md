# fusionhub 部署配置（`docker/`）

> 跟 Jenkins `phpCdPipeline`：`composeFile: docker/docker-compose.yaml`，`stackConfDir: docker`。
> 测/正同一份模板，只靠占位符换端口/镜像/网关；禁止 `:latest`。

## 占位符（共享库 `resources/php/image-deploy.sh` 替换）

| 占位符 | 含义 |
|---|---|
| `__IMAGE__` | 完整镜像 `repo:sha7-arch` |
| `__NAME__` | 项目名 / 容器名（现网 `fusionhub`） |
| `__PUBLISH_PORT__` | 宿主端口（测/正均为 18003） |
| `__STACK__` | `/data/stacks/fusionhub` |
| `__ENV_FILE__` | `/data/stacks/fusionhub/.env` |
| `__VOLUME_ROOT__` | `/data/volumes/fusionhub` |
| `__HOST_GATEWAY__` | 测 `10.0.80.214`；正 `host-gateway` |

## 本目录

| 文件 | 作用 |
|---|---|
| `docker-compose.yaml` | 流水线模板（占位符） |
| `nginx.conf` | `access_log off`；`X-Client-IP`（DCDN） |
| `fpm.conf` / `php.ini` / `supervisord.conf` | 与正式现网一致；首次 seed，已存在不覆盖 |

## 目标机

`/data/stacks/fusionhub/`：流水线重写 compose；`.env`(600)、`current-image`；conf 可手改。
`/data/volumes/fusionhub/storage` → 容器 `/var/www/html/storage`。

## 日志

`LOG_CHANNEL=stack`（`daily` + OTel `stderr`）。nginx/fpm 访问日志关闭，避免污染 edge。
