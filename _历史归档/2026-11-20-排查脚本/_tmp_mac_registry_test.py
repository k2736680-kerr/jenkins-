import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.33.68", username="admin", password="5555", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_mac_registry_test.sh", "/tmp/mrt.sh")
sftp.close()
_, stdout, _ = c.exec_command("bash /tmp/mrt.sh 2>&1; rm -f /tmp/mrt.sh", timeout=500)
print(stdout.read().decode("utf-8", "replace"))
c.close()
