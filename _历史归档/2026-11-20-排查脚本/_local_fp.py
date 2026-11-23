import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

cmd = r'''
echo "=== 155 本地 vega 镜像 ==="
docker images --digests --format '{{.Repository}}:{{.Tag}} | ID={{.ID}} | {{.Size}}' | grep -i vega

echo
echo "=== 逐个看 config digest（镜像内容指纹）==="
for img in $(docker images --format '{{.Repository}}:{{.Tag}}' | grep -i vega-server); do
  cfg=$(docker inspect "$img" --format '{{.Id}}' 2>/dev/null)
  arch=$(docker inspect "$img" --format '{{.Architecture}}' 2>/dev/null)
  created=$(docker inspect "$img" --format '{{.Created}}' 2>/dev/null)
  repo=$(docker inspect "$img" --format '{{json .RepoDigests}}' 2>/dev/null)
  echo "  $img"
  echo "    config  : $cfg"
  echo "    arch    : $arch"
  echo "    created : $created"
  echo "    RepoDigest: $repo"
done

echo
echo "=== php-runtime 是否在 155 本地 ==="
docker images --format '{{.Repository}}:{{.Tag}} | {{.ID}}' | grep php-runtime || echo "NOT_LOCAL"
'''

_, out, err = c.exec_command(cmd, timeout=200)
print(out.read().decode('utf-8', 'replace'))
c.close()
