# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
cmd = r'''
M=/data/volumes/jenkins/jenkins-library-mirror
ls -la $M/vars/phpCdPipeline.groovy
cd $M && git log -3 --oneline && git status -sb
echo '===== CI verify / build block ====='
# find VERIFY_ONLY and docker build nearby
grep -n "VERIFY_ONLY\|docker build\|docker login\|RUNTIME_IMAGE\|CI 先构建\|withCredentials\|registryCredential\|REGISTRY_" $M/vars/phpCdPipeline.groovy | head -80
echo '===== excerpt ====='
# get line numbers for CI build
L=$(grep -n "CI 先构建" $M/vars/phpCdPipeline.groovy | head -1 | cut -d: -f1)
echo CI_LINE=$L
sed -n "$((L-40)),$((L+80))p" $M/vars/phpCdPipeline.groovy
'''
_, o, e = c.exec_command(cmd, timeout=60)
print(o.read().decode("utf-8", "replace"))
print(e.read().decode("utf-8", "replace")[:500])
c.close()
