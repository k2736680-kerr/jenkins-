import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_official_probe.sh", "/tmp/op2.sh")
sftp.close()
_, stdout, _ = c.exec_command("bash /tmp/op2.sh 2>&1 | tail -35", timeout=300)
print(stdout.read().decode("utf-8", "replace"))
c.close()
