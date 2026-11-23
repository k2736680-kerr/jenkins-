# 已废弃（2026-11-19 / r15）
#
# 应用与 nginx/php-fpm 日志统一走 stdout/stderr → Docker json-file → OTel Collector。
# 不再挂 /data/logs/<项目>，不再需要本机 logrotate。
#
# Docker 本地轮转（compose 已配）：
#   driver: json-file
#   max-size: "50m"
#   max-file: "5"
# 覆盖短期排查与采集故障窗口；长期留存由日志平台负责。
#
# 若机器上仍有旧的 /etc/logrotate.d/<项目>，可删除：
#   sudo rm -f /etc/logrotate.d/<项目>
#
# 本文件保留仅为避免旧文档链接 404，请勿再安装。
