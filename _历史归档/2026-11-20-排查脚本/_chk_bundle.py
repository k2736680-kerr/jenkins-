import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "########## 1. 155 上 /tmp/_bundle.tar.gz 内容 ##########"
ls -la /tmp/_bundle.tar.gz
tar tzf /tmp/_bundle.tar.gz
echo
echo "--- 提取 Dockerfile 看有没有 ignore 参数 ---"
mkdir -p /tmp/_chk && rm -rf /tmp/_chk/* 
tar xzf /tmp/_bundle.tar.gz -C /tmp/_chk/
grep -c "ignore-platform-req=php" /tmp/_chk/Dockerfile && echo "有（155上的包是对的）" || echo "没有（155上的包是旧的）"
echo
echo "--- Dockerfile 的 composer install 段 ---"
grep -A8 "composer install" /tmp/_chk/Dockerfile

echo
echo "########## 2. jenkins 容器里的包 ##########"
docker exec jenkins sh -c 'ls -la /tmp/_bundle.tar.gz; tar tzf /tmp/_bundle.tar.gz'

echo
echo "########## 3. 155 业务仓里的 docker/8.2-fpm ##########"
ls -la /home/kerr/vega-build/docker/8.2-fpm/
echo "--- 是否有 ignore 参数 ---"
grep -c "ignore-platform-req=php" /home/kerr/vega-build/docker/8.2-fpm/Dockerfile || echo 0

echo
echo "########## 4. 本地仓库里的定稿/app.Dockerfile（源头）##########"
grep -c "ignore-platform-req=php" /mnt/d/AutoTestTools/Projects/jenkins自动化/定稿/app.Dockerfile 2>/dev/null || echo "路径不对"
'''

_, out, err = c.exec_command(cmd, timeout=180)
print(out.read().decode('utf-8', 'replace'))
c.close()
