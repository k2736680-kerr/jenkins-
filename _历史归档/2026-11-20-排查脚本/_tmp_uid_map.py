import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_uid_map.sh", "/tmp/um.sh")
sftp.close()
cmd = (
    "docker cp /tmp/um.sh jenkins:/tmp/um.sh && "
    "docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new "
    "-o IdentitiesOnly=yes -o BatchMode=yes /tmp/um.sh deploy@10.0.10.14:/tmp/um.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes "
    "-o BatchMode=yes -o ConnectTimeout=20 deploy@10.0.10.14 bash /tmp/um.sh' 2>&1 | tail -70"
)
_, stdout, _ = c.exec_command(cmd, timeout=500)
print(stdout.read().decode("utf-8", "replace"))
c.close()
