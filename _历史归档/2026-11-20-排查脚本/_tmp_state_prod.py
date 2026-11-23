import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_state_prod.sh", "/tmp/sp.sh")
sftp.close()
cmd = (
    "docker cp /tmp/sp.sh jenkins:/tmp/sp.sh && "
    "docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new "
    "-o IdentitiesOnly=yes -o BatchMode=yes /tmp/sp.sh deploy@10.0.10.14:/tmp/sp.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes "
    "-o BatchMode=yes -o ConnectTimeout=20 deploy@10.0.10.14 bash /tmp/sp.sh' 2>&1 | tail -30"
)
_, stdout, _ = c.exec_command(cmd, timeout=400)
print(stdout.read().decode("utf-8", "replace"))
c.close()
