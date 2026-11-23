#!/bin/bash
export XDG_RUNTIME_DIR=/run/user/1005
export DOCKER_HOST=unix:///run/user/1005/docker.sock

echo "########## A. 当前 docker-compose.yaml 原文 ##########"
cat /data/stacks/vega-server/docker-compose.yaml

echo
echo "########## B. 宿主机目录属主 ##########"
ls -ld /data/stacks/vega-server /data/volumes/vega-server /data/logs/vega-server 2>&1
ls -ldn /data/volumes/vega-server/* /data/logs/vega-server/* 2>&1

echo
echo "########## C. 关键：容器内 www-data 映射到宿主机哪个 uid ##########"
echo "--- rootless 的 subuid 范围 ---"
grep '^deploy:' /etc/subuid
echo "--- 容器内 uid 33 对应宿主机 uid ---"
docker exec vega-server bash -lc 'id www-data' 2>&1
echo "--- 容器内写文件，宿主机看到的属主 ---"
docker exec vega-server bash -lc 'echo x > /tmp/uidtest 2>/dev/null; ls -ln /tmp/uidtest' 2>&1
docker exec vega-server bash -lc 'su -s /bin/sh www-data -c "echo x > /var/www/html/storage/framework/cache/.uidtest" 2>/dev/null; ls -ln /var/www/html/storage/framework/cache/.uidtest' 2>&1
echo "--- 宿主机上对应文件的 uid ---"
ls -ln /data/volumes/vega-server/framework/cache/ 2>&1 | head -5

echo
echo "########## D. 容器内进程实际 uid ##########"
docker exec vega-server bash -lc 'ps -eo user,uid,gid,cmd | head -8' 2>&1

echo
echo "########## E. 挂载点对照（宿主机 -> 容器）##########"
docker inspect vega-server --format '{{range .Mounts}}{{.Source}} -> {{.Destination}} (rw={{.RW}}){{println}}{{end}}' 2>&1
