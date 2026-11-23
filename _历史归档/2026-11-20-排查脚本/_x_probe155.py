import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

def mk(host, user, pw, timeout=20):
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(host, username=user, password=pw, timeout=timeout,
              allow_agent=False, look_for_keys=False, banner_timeout=timeout)
    return c

def run(host, user, pw, cmd, t=180):
    c = mk(host, user, pw)
    _, out, err = c.exec_command(cmd, timeout=t)
    o = out.read().decode('utf-8', 'replace')
    e = err.read().decode('utf-8', 'replace')
    c.close()
    return o, e

CMD = r'''
echo "=== 1. 出网能力（构建要抓 getcomposer.org / aliyun）==="
timeout 10 curl -s -o /dev/null -w "aliyun=%{http_code} " https://mirrors.aliyun.com/ 2>&1
timeout 10 curl -s -o /dev/null -w "composer=%{http_code} " https://getcomposer.org/installer 2>&1
timeout 10 curl -s -o /dev/null -w "dockerhub=%{http_code}\n" https://registry-1.docker.io/v2/ 2>&1

echo
echo "=== 2. 本机是否有代理服务 ==="
ss -lntp 2>/dev/null | grep -E ':(17887|7890|1080|8080) ' || echo NO_LOCAL_PROXY
env | grep -iE '^(http|https|no)_proxy' || echo NO_PROXY_ENV

echo
echo "=== 3. docker 拉取能力 ==="
timeout 60 docker pull docker.m.daocloud.io/library/php:8.2-fpm 2>&1 | tail -3

echo
echo "=== 4. vega-build 目录内容 ==="
ls -la /home/kerr/vega-build 2>&1 | head -25
echo "--- 是不是 git 仓 ---"
git -C /home/kerr/vega-build remote -v 2>&1 | head -3
git -C /home/kerr/vega-build log --oneline -3 2>&1

echo
echo "=== 5. 仓库登录态 ==="
timeout 10 curl -s -o /dev/null -w "v2=%{http_code}\n" https://moyoung-ap-southeast-1.cr.volces.com/v2/
python3 - <<PY 2>/dev/null || true
import json
d=json.load(open("/home/kerr/.docker/config.json"))
print("auths:", list(d.get("auths",{}).keys()))
PY

echo
echo "=== 6. docker manifest 支持 ==="
docker manifest --help 2>&1 | head -3
docker buildx ls 2>&1 | head -5
'''

o, e = run('10.0.30.155', 'kerr', 'hdfs@100.com', CMD, 240)
print(o)
if e.strip(): print('[stderr]', e[:600])
