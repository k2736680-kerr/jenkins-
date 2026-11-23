#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## 实验：容器内不同身份写文件，宿主机看到什么属主 ##########"
echo
echo "宿主机 deploy 的 uid/gid:"
id deploy

echo
echo "--- 容器内以 root 写（nginx/php-fpm master）---"
docker exec vega-server bash -lc 'echo from_root > /tmp/t_root; ls -n /tmp/t_root'
echo "宿主机看到:"; ls -n /tmp/t_root 2>&1

echo
echo "--- 容器内以 www-data 写（php-fpm worker，Laravel 实际执行者）---"
docker exec vega-server bash -lc 'su -s /bin/sh www-data -c "echo from_www > /tmp/t_www" 2>&1; ls -n /tmp/t_www 2>&1'
echo "宿主机看到:"; ls -n /tmp/t_www 2>&1

echo
echo "########## 结论：容器 uid -> 宿主机 uid 映射表 ##########"
docker exec vega-server bash -lc 'id -u; id www-data -u' 2>&1
echo "宿主机 /etc/subuid:"; grep '^deploy:' /etc/subuid

echo
echo "########## 直接用 deploy 属主的目录做写入测试 ##########"
TESTDIR=/data/volumes/vega-server/_mapping_test
rm -rf "$TESTDIR" 2>/dev/null
mkdir -p "$TESTDIR"
chmod 755 "$TESTDIR"
echo "目录属主: $(ls -ldn "$TESTDIR")"

echo "--- 容器内 root 写入 ---"
docker exec vega-server bash -lc "echo a > /var/www/html/storage/framework/_mapping_test/f1 2>&1 && echo ROOT_WRITE_OK || echo ROOT_WRITE_FAIL"
echo "宿主机 f1: $(ls -ln "$TESTDIR/f1" 2>/dev/null || echo none)"

echo "--- 容器内 www-data 写入 ---"
docker exec vega-server bash -lc "su -s /bin/sh www-data -c 'echo b > /var/www/html/storage/framework/_mapping_test/f2' 2>&1 && echo WWW_WRITE_OK || echo WWW_WRITE_FAIL"
echo "宿主机 f2: $(ls -ln "$TESTDIR/f2" 2>/dev/null || echo none)"

rm -rf "$TESTDIR" 2>/dev/null
