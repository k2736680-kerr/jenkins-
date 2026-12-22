// 启动守卫：先备份主配置，再检查「测试环境发布 / 生产环境发布」权限还在不在。
//
// 为什么：2026-12-22 发现 Role Strategy 里所有角色的 TestRelease / ProdRelease 都不见了
// （config.xml 里 0 条），项目管理员点「批准发布」没有效果。丢失原因没有定位到单次重启，
// 但 security.groovy 每次启动都会 j.save()，只要加载时丢了，下一次保存就变成永久丢失。
// 所以：
//   1. 文件名以 00 开头，排在所有会保存配置的脚本前面运行。
//   2. 启动时把 config.xml 复制到 /var/jenkins_home/backup/config-boot/，保留最近 20 份。
//   3. 检查有没有任何项目角色带 ProdRelease；没有就在日志里写 WARNING（关键字 [role-guard]），
//      恢复办法见 shared/docs/权限分配说明.md「权限丢失时恢复」。
// 只读检查和备份，不改任何权限。

import com.michelin.cio.hudson.plugins.rolestrategy.RoleBasedAuthorizationStrategy
import com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.logging.Logger
import jenkins.model.Jenkins

def log = Logger.getLogger('role-guard')
try {
    def home = Jenkins.get().rootDir
    def cfg = new File(home, 'config.xml')
    def dir = new File(home, 'backup/config-boot')
    dir.mkdirs()
    if (cfg.exists()) {
        def ts = new Date().format("yyyyMMdd'T'HHmmss", TimeZone.getTimeZone('UTC'))
        Files.copy(cfg.toPath(), new File(dir, "config.xml.${ts}").toPath(), StandardCopyOption.REPLACE_EXISTING)
        def old = (dir.listFiles() ?: []).findAll { it.name.startsWith('config.xml.') }.sort { it.name }
        if (old.size() > 20) {
            old.take(old.size() - 20).each { it.delete() }
        }
    }
    def s = Jenkins.get().authorizationStrategy
    if (s instanceof RoleBasedAuthorizationStrategy) {
        def m = s.getRoleMap(RoleType.Project)
        def withProd = m.getRoles().findAll { r -> r.permissions.any { it.id == 'hudson.model.Item.ProdRelease' } }
        def withTest = m.getRoles().findAll { r -> r.permissions.any { it.id == 'hudson.model.Item.TestRelease' } }
        if (withProd.isEmpty() || withTest.isEmpty()) {
            log.warning("[role-guard] WARNING 没有任何项目角色带 ProdRelease/TestRelease（prod=${withProd.size()} test=${withTest.size()}）；项目管理员将无法审批，请按权限分配说明恢复")
            println "[role-guard] WARNING release permissions missing prod=${withProd.size()} test=${withTest.size()}"
        } else {
            println "[role-guard] ok prod-roles=${withProd.size()} test-roles=${withTest.size()}"
        }
    }
} catch (Throwable t) {
    println "[role-guard] failed: ${t}"
}
