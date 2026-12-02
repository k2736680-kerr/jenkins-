# deneb 部署定稿（跟正式服同构）

- `Dockerfile` / `Dockerfile.x86`：仓库根目录（arm64 / amd64，只差基础镜像）
- 本目录：`docker-compose.yaml` + `nginx.conf` / `php.ini` / `fpm.conf` / `supervisord.conf`（内容取自正式机现网）
- 目标机：`/data/stacks/deneb/`（compose 由流水线按模板重写；conf 首次从本目录落下，之后可手改）
- `.env`：只在目标机，不进 git；测试/正式各用各的，用 `env_file` 注入
- 根目录旧 `docker-compose.yaml` / `docker-compose.yml` 是历史文件，流水线不用
