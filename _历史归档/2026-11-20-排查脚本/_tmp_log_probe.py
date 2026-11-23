import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_log_probe.sh", "/tmp/lp.sh")
sftp.close()
cmd = (
    "docker cp /tmp/lp.sh jenkins:/tmp/lp.sh && "
    "docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new "
    "-o IdentitiesOnly=yes -o BatchMode=yes /tmp/lp.sh deploy@10.0.10.14:/tmp/lp.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes "
    "-o BatchMode=yes -o ConnectTimeout=20 deploy@10.0.10.14 bash /tmp/lp.sh' 2>&1 | tail -45"
)
_, stdout, _ = c.exec_command(cmd, timeout=500)
print(stdout.read().decode("utf-8", "replace"))
c.close()
