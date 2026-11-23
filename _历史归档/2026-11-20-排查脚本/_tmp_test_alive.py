import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.80.214", username="kerr", password="kerr198", timeout=20,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_test_alive.sh", "/tmp/ta.sh")
sftp.close()
_, stdout, _ = c.exec_command("echo kerr198 | sudo -S -p '' bash /tmp/ta.sh; rm -f /tmp/ta.sh", timeout=120)
print(stdout.read().decode("utf-8", "replace"))
c.close()
