# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
echo === approvers ===
grep -n "permittedProdReleasers\|submitter\|PROD_APPROVER\|正式环境发布" /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -30
echo === log ===
L=/var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds/54/log
echo LINES=$(wc -l <$L)
grep Finished "$L" || echo STILL
sed "s/\x1b\[[0-9;]*m//g" "$L" | grep -E "Successfully tagged .*arm64|docker push|审批|Waiting for|input|ERROR|Finished|phpCd |Step 1[0-9]/23|Step 2[0-3]/23|skip composer" | tail -20
echo ---tail---
tail -6 "$L" | sed "s/\x1b\[[0-9;]*m//g"
' ''',
    timeout=40,
)
print(o.read().decode("utf-8", "replace"))
c.close()
