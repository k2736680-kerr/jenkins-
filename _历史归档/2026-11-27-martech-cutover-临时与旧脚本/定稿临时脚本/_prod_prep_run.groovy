import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey
import com.cloudbees.plugins.credentials.CredentialsProvider
import hudson.security.ACL
import jenkins.model.Jenkins

def creds = CredentialsProvider.lookupCredentials(BasicSSHUserPrivateKey.class, Jenkins.instance, ACL.SYSTEM, Collections.emptyList())
def c = creds.find { it.id == 'prod-ssh' }
if (c == null) { println 'NO_CRED'; return }
def key = c.privateKeySource.getPrivateKeys().get(0)
def kf = new File('/tmp/martech-prod-ssh.key')
kf.text = key.endsWith('\n') ? key : (key + '\n')
['chmod', '600', '/tmp/martech-prod-ssh.key'].execute().waitFor()
def sshBase = ['ssh', '-i', '/tmp/martech-prod-ssh.key', '-o', 'BatchMode=yes', '-o', 'IdentitiesOnly=yes', '-o', 'StrictHostKeyChecking=accept-new', '-p', '8722', 'deploy@100.105.26.78']
def run = { String remoteCmd ->
    def pb = new ProcessBuilder(sshBase + [remoteCmd])
    pb.redirectErrorStream(true)
    def p = pb.start()
    def out = new StringBuffer()
    p.inputStream.eachLine { out.append(it).append('\n') }
    def rc = p.waitFor()
    println out.toString()
    if (rc != 0) throw new RuntimeException('ssh rc=' + rc)
    return out.toString()
}

// Remote prep script: never echo OTEL header value
def remote = '''
set -euo pipefail
STACK=/data/stacks/martechmng-be
cd "$STACK"
mkdir -p backup

# backup running image
if docker inspect martechmng-be >/dev/null 2>&1; then
  docker inspect martechmng-be --format '{{.Config.Image}}' | tee backup/pre-cutover-image.txt
fi

# current-image writable by deploy
touch current-image
chmod 600 current-image

# Build otel.env from live container env (or old compose) without printing secrets
python3 - <<'PY'
import os, re, pathlib, subprocess
stack = pathlib.Path('/data/stacks/martechmng-be')
keys = [
  'OTEL_SDK_DISABLED','OTEL_EXPORTER_OTLP_ENDPOINT','OTEL_EXPORTER_OTLP_PROTOCOL',
  'OTEL_EXPORTER_OTLP_INSECURE','OTEL_EXPORTER_OTLP_HEADERS','OTEL_SERVICE_NAME',
  'OTEL_SERVICE_VERSION','OTEL_RESOURCE_ATTRIBUTES'
]
vals = {}
# prefer running container
try:
    out = subprocess.check_output(['docker','inspect','martechmng-be','--format','{{range .Config.Env}}{{println .}}{{end}}'], text=True)
    for line in out.splitlines():
        if '=' in line:
            k,v = line.split('=',1)
            if k in keys:
                vals[k] = v
except Exception:
    pass
# fallback: parse compose environment block
if 'OTEL_EXPORTER_OTLP_HEADERS' not in vals:
    text = (stack/'docker-compose.yaml').read_text(errors='replace')
    for k in keys:
        m = re.search(rf'{k}:\\s*"?([^"\\n]+)"?', text)
        if m:
            vals[k] = m.group(1).strip().strip('"')
missing = [k for k in keys if k not in vals]
if missing:
    raise SystemExit('missing otel keys: ' + ','.join(missing))
lines = [f'{k}={vals[k]}' for k in keys]
path = stack/'otel.env'
path.write_text('\\n'.join(lines) + '\\n')
os.chmod(path, 0o600)
print('otel.env written keys=', ','.join(keys), 'bytes=', path.stat().st_size)
PY

# override: host network + reset ports (Compose 2.24+). NO ports mappings.
cat > docker-compose.override.yaml <<'YAML'
# 手改；流水线不覆盖。正式机 host 网络。
services:
  app:
    network_mode: host
    ports: !reset []
    stop_grace_period: 60s
    volumes:
      - /data/stacks/martechmng-be/config.yaml:/app/config.yaml:ro
      - /data/stacks/martechmng-be/admob:/app/pkg/storage/admob:rw
    environment:
      OTEL_SERVICE_VERSION: prod
      OTEL_EXPORTER_OTLP_ENDPOINT: http://127.0.0.1:4318
      OTEL_RESOURCE_ATTRIBUTES: deployment.environment.name=prod
    extra_hosts: !reset []
YAML

# minimal base for config validation (pipeline will overwrite on deploy)
cat > docker-compose.yaml <<'YAML'
services:
  app:
    image: placeholder
    container_name: martechmng-be
    env_file:
      - otel.env
    ports:
      - "2053:8082"
YAML

docker compose version
docker compose -f docker-compose.yaml -f docker-compose.override.yaml config >/tmp/martech-compose.out
echo "compose_config_ok lines=$(wc -l </tmp/martech-compose.out)"
# prove ports reset / host mode without dumping secrets
grep -E 'network_mode:|ports:|published:|target:' /tmp/martech-compose.out | head -20 || true
grep -A2 '^server:' config.yaml | head -5
curl -s -o /dev/null -w "health2053:%{http_code}\\n" http://127.0.0.1:2053/
ls -la otel.env docker-compose.override.yaml current-image backup/pre-cutover-image.txt
echo PREP_OK
'''

println '=== PROD PREP ==='
run(remote)
