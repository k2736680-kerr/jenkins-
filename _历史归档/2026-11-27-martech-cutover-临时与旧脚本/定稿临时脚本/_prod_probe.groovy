import com.cloudbees.jenkins.plugins.sshcredentials.impl.BasicSSHUserPrivateKey
import com.cloudbees.plugins.credentials.CredentialsProvider
import hudson.security.ACL
import jenkins.model.Jenkins

def creds = CredentialsProvider.lookupCredentials(BasicSSHUserPrivateKey.class, Jenkins.instance, ACL.SYSTEM, Collections.emptyList())
def c = creds.find { it.id == 'prod-ssh' }
if (c == null) { println 'NO_CRED'; return }
def key = c.privateKeySource.getPrivateKeys().get(0)
def f = new File('/tmp/martech-prod-ssh.key')
f.text = key.endsWith('\n') ? key : (key + '\n')
['chmod', '600', '/tmp/martech-prod-ssh.key'].execute().waitFor()
def cmd = [
  'ssh', '-i', '/tmp/martech-prod-ssh.key',
  '-o', 'BatchMode=yes', '-o', 'IdentitiesOnly=yes', '-o', 'StrictHostKeyChecking=accept-new',
  '-p', '8722', 'deploy@100.105.26.78',
  'hostname; id; ls -la /data/stacks/martechmng-be 2>/dev/null || echo NO_STACK; docker ps -a --format "{{.Names}} {{.Image}} {{.Status}}" | grep -i martech || true; test -f /data/stacks/martechmng-be/otel.env && echo HAS_OTEL || echo NO_OTEL; test -f /data/stacks/martechmng-be/docker-compose.override.yaml && (echo HAS_OVERRIDE; cat /data/stacks/martechmng-be/docker-compose.override.yaml) || echo NO_OVERRIDE; test -f /data/stacks/martechmng-be/config.yaml && echo HAS_CONFIG || echo NO_CONFIG; test -d /data/stacks/martechmng-be/admob && echo HAS_ADMOB || echo NO_ADMOB'
]
def pb = new ProcessBuilder(cmd)
pb.redirectErrorStream(true)
def p = pb.start()
def out = new StringBuffer()
p.inputStream.eachLine { out.append(it).append('\n') }
p.waitFor()
println 'RC=' + p.exitValue()
println out.toString()
