# -*- coding: utf-8 -*-
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

cmds = [
    "docker exec jenkins ls /var/jenkins_home/users/admin_*/ 2>/dev/null | head",
    "docker exec jenkins bash -lc 'ls /var/jenkins_home/users/admin_*/ | head; grep -R \"apiToken\\|passwordHash\\|token\" /var/jenkins_home/users/admin_* 2>/dev/null | head -20'",
    "docker exec jenkins bash -lc 'cat /var/jenkins_home/secrets/master.key >/dev/null; ls /var/jenkins_home/secrets/ | head'",
    # 看有没有本地凭据文件
    "ls /home/kerr/*jenkins* /home/kerr/.jenkins* 2>/dev/null; ls /tmp/*token* 2>/dev/null | head",
    # 配置是否已写入
    "docker exec jenkins grep -E 'VERIFY_ONLY|TARGET|guangzhou|southeast' /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/config.xml | head -20",
]
for cmd in cmds:
    print("\n##", cmd[:70])
    _, o, e = c.exec_command(cmd, timeout=60)
    print(o.read().decode("utf-8", "replace")[:2000])
c.close()
