# -*- coding: utf-8 -*-
"""Force library Dockerfile to win over stale business-repo copy for known fix files."""
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)

def run(cmd, timeout=120):
    _, o, e = c.exec_command(cmd, timeout=timeout)
    return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

# Show materializeVegaDockerContext
out, _ = run(
    r"""docker exec jenkins bash -lc '
sed -n "/def materializeVegaDockerContext/,/^def /p" /var/jenkins_home/jenkins-library-mirror/vars/phpCdPipeline.groovy | head -120
'"""
)
print(out[:5000])

# Also check newest build again
out, _ = run(
    "docker exec jenkins bash -lc '"
    "ls -1 /var/jenkins_home/jobs/moyoung-service/jobs/vega/jobs/vega-server/builds | grep -E \"^[0-9]+$\" | sort -n | tail -3'"
)
print("builds:", out)
c.close()
