# -*- coding: utf-8 -*-
import sys, paramiko
sys.stdout.reconfigure(encoding="utf-8")
c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com",
          timeout=20, allow_agent=False, look_for_keys=False)
_, o, _ = c.exec_command(
    r'''docker exec jenkins bash -lc '
python3 - << "PY"
from pathlib import Path
t=Path("/var/jenkins_home/credentials.xml").read_text(encoding="utf-8", errors="replace")
# print credential blocks headers only
import re
for m in re.finditer(r"<([^ >]+) plugin=\"([^\"]+)\">", t):
    pass
# split on domain or entry
parts=re.split(r"(?=<(?:com\.cloudbees\.plugins\.credentials\.domains\.Domain>|[^<]*CredentialsImpl|basicSSHUserPrivateKey))", t)
print("len", len(t))
for m in re.finditer(r"<(id)>([^<]+)</\1>", t):
    start=max(0, m.start()-400)
    chunk=t[start:m.end()+200]
    cls=re.findall(r"<([A-Za-z0-9\.]+)", chunk)
    user=re.search(r"<username>([^<]*)</username>", chunk)
    print(m.group(2), "user=", user.group(1) if user else "-", "near=", [c for c in cls if "redential" in c or "SSH" in c or "Key" in c][:4])
PY
' ''',
    timeout=30,
)
print(o.read().decode("utf-8", "replace"))
c.close()
