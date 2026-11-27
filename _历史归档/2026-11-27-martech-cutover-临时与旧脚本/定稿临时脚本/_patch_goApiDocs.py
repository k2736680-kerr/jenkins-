from pathlib import Path

# Host path (bind-mounted Jenkins home)
p = Path("/data/volumes/jenkins/jenkins-library-mirror/vars/goApiDocs.groovy")
text = p.read_text()
if 'APIFOX_BRANCH:=' in text:
    print("already patched")
    raise SystemExit(0)
lines = text.splitlines(True)
out = []
changed = False
in_import = False
for line in lines:
    if "def importApifox" in line:
        in_import = True
    if in_import and (not changed) and "set -euo pipefail" in line:
        out.append(line.replace("set -euo pipefail", "set -eo pipefail"))
        out.append('                : "${APIFOX_BRANCH:=}"\n')
        changed = True
        continue
    out.append(line)
if not changed:
    raise SystemExit("patch failed: set -euo not found in importApifox")
p.write_text("".join(out))
print("patched", p)
