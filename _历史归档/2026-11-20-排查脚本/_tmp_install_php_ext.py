import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.33.68", username="admin", password="5555", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_install_php_ext.sh", "/tmp/ipe.sh")
sftp.close()
_, stdout, _ = c.exec_command("bash /tmp/ipe.sh 2>&1; rm -f /tmp/ipe.sh", timeout=2400)
print(stdout.read().decode("utf-8", "replace"))
c.close()
