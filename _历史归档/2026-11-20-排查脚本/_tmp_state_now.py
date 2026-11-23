import paramiko

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect("10.0.30.155", username="kerr", password="hdfs@100.com", timeout=25,
          allow_agent=False, look_for_keys=False)
sftp = c.open_sftp()
sftp.put(r"d:\AutoTestTools\Projects\jenkins自动化\_tmp_state_now.sh", "/tmp/sn.sh")
sftp.close()
cmd = (
    "docker cp /tmp/sn.sh jenkins:/tmp/sn.sh && "
    "docker exec jenkins bash -lc 'scp -q -i /tmp/prodkey -o StrictHostKeyChecking=accept-new "
    "-o IdentitiesOnly=yes -o BatchMode=yes /tmp/sn.sh deploy@10.0.10.14:/tmp/sn.sh && "
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=accept-new -o IdentitiesOnly=yes "
    "-o BatchMode=yes -o ConnectTimeout=20 deploy@10.0.10.14 bash /tmp/sn.sh' 2>&1 | tail -30"
)
_, stdout, _ = c.exec_command(cmd, timeout=400)
print(stdout.read().decode("utf-8", "replace"))

print("=== 155 构建进度 ===")
_, stdout2, _ = c.exec_command(
    "ps -eo etime,cmd 2>/dev/null | grep -E 'docker build.*arm64' | grep -v grep | head -1 | cut -c1-50; "
    "docker images moyoung-ap-southeast-1.cr.volces.com/service/vega-server --format '{{.Tag}} {{.Size}}' | head -6",
    timeout=60)
print(stdout2.read().decode("utf-8", "replace"))
c.close()
