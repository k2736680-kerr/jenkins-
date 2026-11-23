# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, e = c.exec_command(
    "docker exec jenkins sed -n '100,160p' /var/jenkins_home/credentials.xml",
    timeout=20,
)
text = o.read().decode("utf-8", "replace")
err = e.read().decode("utf-8", "replace")
# redact private key material
lines = []
skip = False
for line in text.splitlines():
    if "privateKey" in line or "passphrase" in line or "secretBytes" in line or "password>" in line.lower() and "username" not in line:
        if "<privateKey>" in line or "password>" in line:
            lines.append("[redacted]")
            continue
    if "<privateKeySource" in line or "<privateKey>" in line:
        skip = True
        lines.append("[redacted-key]")
        continue
    if skip:
        if "</privateKey>" in line or "</privateKeySource>" in line or "</sources>" in line:
            skip = False
        continue
    lines.append(line)
print("\n".join(lines))
print("ERR", err[:300])
c.close()
