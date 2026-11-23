import sys, paramiko

sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

migrate = r'''#!/bin/bash
SRC=/www/wwwroot/vega-server/public/uploads
DST=/data/volumes/vega-server/uploads

echo "########## 1. 迁移前确认 ##########"
echo "--- 源 ---"
du -sh $SRC 2>/dev/null
echo "  文件数: $(find $SRC -type f 2>/dev/null | wc -l)"
echo "--- 目标分区剩余空间 ---"
df -h /data | tail -1
echo "--- 目标是否已存在 ---"
ls -ld $DST 2>/dev/null || echo "  不存在（将创建）"

echo
echo "########## 2. 开始 rsync ##########"
mkdir -p $DST
date '+%H:%M:%S start'
rsync -a --info=progress2 \
  --exclude='*.tmp' \
  --exclude='.git' \
  $SRC/ $DST/ 2>&1 | tail -5
RC=$?
date '+%H:%M:%S end'
echo "RSYNC_RC=$RC"

echo
echo "########## 3. 迁移结果 ##########"
echo "--- 目标大小 ---"
du -sh $DST 2>/dev/null
echo "  文件数: $(find $DST -type f 2>/dev/null | wc -l)"
echo
echo "--- 抽查 451 目录 ---"
ls $DST/vega-project/451/ 2>/dev/null | head -3
echo
echo "--- 对比文件数（必须一致）---"
S=$(find $SRC -type f 2>/dev/null | wc -l)
D=$(find $DST -type f 2>/dev/null | wc -l)
echo "  源: $S   目标: $D"
[ "$S" = "$D" ] && echo "  ✅ 一致" || echo "  ⚠️ 不一致"

echo
echo "########## 4. 属主 ##########"
ls -ld $DST
echo "--- 子目录抽查 ---"
ls -ld $DST/vega-project 2>/dev/null
'''

sftp = c.open_sftp()
with sftp.file('/tmp/mig.sh', 'w') as f:
    f.write(migrate)
sftp.close()
c.exec_command('docker cp /tmp/mig.sh jenkins:/tmp/mig.sh', timeout=60)[1].read()

drv = '''#!/bin/bash
scp -q -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  /tmp/mig.sh deploy@10.0.10.14:/tmp/mig.sh
ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes \\
  deploy@10.0.10.14 "bash /tmp/mig.sh"
'''
sftp = c.open_sftp()
with sftp.file('/tmp/migdrv.sh', 'w') as f:
    f.write(drv)
sftp.close()
c.exec_command('docker cp /tmp/migdrv.sh jenkins:/tmp/migdrv.sh', timeout=60)[1].read()

_, o, e = c.exec_command('docker exec jenkins bash /tmp/migdrv.sh', timeout=1800)
print(o.read().decode('utf-8', 'replace'))
er = e.read().decode('utf-8', 'replace')
if er.strip() and 'Authorized' not in er:
    print('STDERR:', er[:400])
c.close()
