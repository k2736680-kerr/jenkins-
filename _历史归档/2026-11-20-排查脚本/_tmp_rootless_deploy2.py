import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_rootless_deploy2.sh", "/tmp/rd2.sh")
sftp.close()
cmd = (
    "docker cp /tmp/rd2.sh jenkins:/tmp/rd2.sh && "
    "docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new "
    "-o IdentitiesOnly=yes -o BatchMode=yes /tmp/rd2.sh deploy@10.0.10.14:/tmp/rd2.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes "
    "-o BatchMode=yes -o ConnectTimeout=20 deploy@10.0.10.14 bash /tmp/rd2.sh' 2>&1 | tail -40"
)
_, stdout, _ = c.exec_command(cmd, timeout=900)
print(stdout.read().decode("utf-8", "replace"))
c.close()
