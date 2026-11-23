#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## 1. 日志目录真实状态 ##########"
echo "宿主机:"; ls -ld /data/logs/vega-server /data/logs/vega-server/* 2>&1
echo "容器内:"; docker exec vega-server bash -lc 'ls -ld /var/www/html/storage/logs /var/www/html/storage 2>&1' 2>&1

echo
echo "########## 2. 容器内 www-data 能否写日志目录 ##########"
docker exec vega-server bash -lc '
id www-data
ls -ld /var/www/html/storage/logs
touch /var/www/html/storage/logs/.t 2>&1 && echo WRITE_OK || echo WRITE_FAIL
' 2>&1

echo
echo "########## 3. 直接把日志输出到 stdout（临时绕过）##########"
docker exec vega-server bash -lc 'php -r "
require \"/var/www/html/vendor/autoload.php\";
\$app = require \"/var/www/html/bootstrap/app.php\";
\$k = \$app->make(Illuminate\Contracts\Console\Kernel::class);
\$k->bootstrap();
echo \"log_channel=\".config(\"logging.default\").PHP_EOL;
echo \"storage_path=\".storage_path().PHP_EOL;
try {
  Illuminate\Support\Facades\Log::error(\"probe-test\");
  echo \"LOG_WRITE_OK\".PHP_EOL;
} catch (Throwable \$e) {
  echo \"LOG_WRITE_FAIL \".get_class(\$e).\": \".substr(\$e->getMessage(),0,200).PHP_EOL;
}
"' 2>&1 | tail -8

echo
echo "########## 4. 检查 FaceController 依赖 ##########"
docker exec vega-server bash -lc 'ls -l /var/www/html/app/Admin/Controllers/FaceController.php 2>&1; grep -n "use \|extends " /var/www/html/app/Admin/Controllers/FaceController.php 2>/dev/null | head -12' 2>&1

echo
echo "########## 5. PHP 扩展完整性 ##########"
docker exec vega-server bash -lc 'php -m 2>/dev/null | tr "\n" " " | fold -w 200' 2>&1
