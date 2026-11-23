import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_check_155.sh", "/tmp/c155.sh")
sftp.close()
_, stdout, _ = c.exec_command("bash /tmp/c155.sh 2>&1 | tail -40", timeout=180)
print(stdout.read().decode("utf-8", "replace"))
c.close()
