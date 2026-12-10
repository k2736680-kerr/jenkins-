import com.michelin.cio.hudson.plugins.rolestrategy.Role
import com.michelin.cio.hudson.plugins.rolestrategy.RoleBasedAuthorizationStrategy
import com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType
import hudson.model.User
import jenkins.model.Jenkins
import jenkins.security.ApiTokenProperty
import org.jenkinsci.plugins.prometheus.config.PrometheusConfiguration

def config = PrometheusConfiguration.get()
config.setUseAuthenticatedEndpoint(true)
config.setCollectingMetricsPeriodInSeconds(30L)
config.setCollectDiskUsage(false)
config.save()

def strategy = RoleBasedAuthorizationStrategy.instance
def roleMap = strategy.getRoleMap(RoleType.Global)
def role = roleMap.getRole('prometheus-scrape')
if (role == null) {
    role = new Role(
        'prometheus-scrape',
        '.*',
        ['hudson.model.Hudson.Read', 'jenkins.metrics.api.Metrics.View'] as Set,
        '',
        'Read Jenkins Prometheus metrics'
    )
    roleMap.addRole(role)
}
def assigned = roleMap.getSidsForRole('prometheus-scrape')
if (assigned == null || !assigned.contains('prometheus')) {
    roleMap.assignRole(role, 'prometheus')
}
Jenkins.instance.save()

def tokenFile = new File('/var/jenkins_home/secrets/prometheus-scrape-token')
if (tokenFile.exists() && tokenFile.length() > 0) {
    return
}

def user = User.getById('prometheus', true)
def tokens = user.getProperty(ApiTokenProperty.class).tokenStore
def generated = tokens.generateNewToken('prometheus-scrape')
user.save()

tokenFile.parentFile.mkdirs()
tokenFile.text = generated.plainValue
tokenFile.setReadable(false, false)
tokenFile.setWritable(false, false)
tokenFile.setReadable(true, true)
tokenFile.setWritable(true, true)
println('Created Jenkins API token for prometheus scrape')
