import time
import paramiko

def try_connect(host, user, pw, port=22, tries=3):
    last = None
    for _ in range(tries):
        try:
            c = paramiko.SSHClient()
            c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
            c.connect(host, port=port, username=user, password=pw, timeout=20,
                      allow_agent=False, look_for_keys=False, banner_timeout=20)
            return c
        except Exception as exc:
            last = exc
            time.sleep(3)
    raise last

for pw in ["5555", "5555\n"]:
    try:
        c = try_connect("10.0.33.68", "admin", pw.strip())
        _, stdout, _ = c.exec_command(
            "echo OK; uname -m; sw_vers 2>/dev/null | head -2; whoami", timeout=30)
        print("=== connected with pw ===")
        print(stdout.read().decode("utf-8", "replace"))
        c.close()
        break
    except Exception as exc:
        print(f"fail: {type(exc).__name__}: {exc}")
