import sys, paramiko
sys.stdout.reconfigure(encoding='utf-8')

c = paramiko.SSHClient()
c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
c.connect('10.0.30.155', username='kerr', password='hdfs@100.com', timeout=20,
          allow_agent=False, look_for_keys=False)

inner = (
    "ssh -i /tmp/prodkey -o StrictHostKeyChecking=no -o IdentitiesOnly=yes -o BatchMode=yes "
    "deploy@10.0.10.14 "
    "'export XDG_RUNTIME_DIR=/run/user/$(id -u); "
    "export DOCKER_HOST=unix:///run/user/$(id -u)/docker.sock; "
    "ls -la /tmp/pull-base.sh 2>&1; "
    "echo ---; "
    "nohup setsid /tmp/pull-base.sh >/tmp/pull.log 2>&1 </dev/null & "
    "sleep 6; "
    "echo ---LOG---; head -12 /tmp/pull.log 2>/dev/null; "
    "echo ---PROC---; ps aux | grep -c \"[d]ocker pull\"'"
)

_, out, err = c.exec_command(f'docker exec jenkins bash -c {inner!r}', timeout=180)
print('=== 执行结果 ===')
print(out.read().decode('utf-8', 'replace'))
e = err.read().decode('utf-8', 'replace')
if e.strip():
    print('STDERR:', e[:500])
c.close()