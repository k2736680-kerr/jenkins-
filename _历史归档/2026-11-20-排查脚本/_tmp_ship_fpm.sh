#!/bin/bash
set -e
NEW=moyoung-ap-southeast-1.cr.volces.com/service/vega-server:b3c3ab6-arm64-fpm
echo "=== 1. 打包 ==="
docker save "$NEW" | gzip -1 > /tmp/vega-fpm.tar.gz
ls -lh /tmp/vega-fpm.tar.gz

echo "=== 2. 放入 jenkins 容器 ==="
docker cp /tmp/vega-fpm.tar.gz jenkins:/tmp/vega-fpm.tar.gz
echo COPIED

echo "=== 3. 传到正式机 ==="
time docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes /tmp/vega-fpm.tar.gz deploy@10.0.10.14:/tmp/vega-fpm.tar.gz' && echo SCP_DONE

echo "=== 4. 确认 ==="
docker exec jenkins bash -lc 'ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes -o BatchMode=yes deploy@10.0.10.14 "ls -lh /tmp/vega-fpm.tar.gz"'
