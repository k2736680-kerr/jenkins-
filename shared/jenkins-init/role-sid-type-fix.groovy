// 角色分配里的「类型」自动纠正：EITHER → USER。
//
// 为什么：Role Strategy 按「人 + 类型」分行。用脚本 / API / 直接改 config.xml 加人时没写 type="USER"，
// 会被存成 EITHER，分配页同一个人出现两行，标 Ambiguous，管理页顶上报警。
// 我们只用钉钉登录的「用户」，不用组（authenticated 等内置组是 GROUP，不受影响），所以 EITHER 一律改成 USER。
// 只改类型，不增减任何人的角色。
//
// 什么时候跑：
//   1. Jenkins 启动时跑一次（放在 init.groovy.d）。
//   2. 之后每次 Jenkins 主配置保存（有人改角色分配就会保存），过 3 秒再查一次。
// 日志关键字：[role-sid-type-fix]

import com.michelin.cio.hudson.plugins.rolestrategy.AuthorizationType
import com.michelin.cio.hudson.plugins.rolestrategy.PermissionEntry
import com.michelin.cio.hudson.plugins.rolestrategy.RoleBasedAuthorizationStrategy
import com.synopsys.arc.jenkins.plugins.rolestrategy.RoleType
import hudson.XmlFile
import hudson.model.Saveable
import hudson.model.listeners.SaveableListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger
import jenkins.model.Jenkins
import jenkins.util.Timer

class RoleSidTypeFix {
    static final Logger LOG = Logger.getLogger('role-sid-type-fix')
    static final AtomicBoolean PENDING = new AtomicBoolean(false)
    static volatile boolean FIXING = false

    /** 返回改了几条。 */
    static synchronized int fix() {
        def j = Jenkins.get()
        def s = j.getAuthorizationStrategy()
        if (!(s instanceof RoleBasedAuthorizationStrategy)) {
            return 0
        }
        int changed = 0
        [RoleType.Global, RoleType.Project, RoleType.Slave].each { type ->
            def map = s.getRoleMap(type)
            if (map == null) {
                return
            }
            // 先收集，再改，避免边遍历边改
            def todo = []
            map.getGrantedRolesEntries().each { role, entries ->
                entries.each { e ->
                    if (e.getType() == AuthorizationType.EITHER) {
                        todo << [role, e]
                    }
                }
            }
            todo.each { pair ->
                def role = pair[0]
                def e = pair[1]
                map.unAssignRole(role, e)
                map.assignRole(role, new PermissionEntry(AuthorizationType.USER, e.getSid()))
                LOG.info("[role-sid-type-fix] ${type} ${role.getName()}: ${e.getSid()} EITHER -> USER")
                changed++
            }
        }
        if (changed > 0) {
            FIXING = true
            try {
                j.save()
            } finally {
                FIXING = false
            }
            LOG.info("[role-sid-type-fix] fixed ${changed} entr(ies), saved")
        }
        return changed
    }

    static void schedule() {
        if (FIXING || !PENDING.compareAndSet(false, true)) {
            return
        }
        Timer.get().schedule({
            PENDING.set(false)
            try {
                fix()
            } catch (Throwable t) {
                LOG.warning("[role-sid-type-fix] failed: " + t)
            }
        } as Runnable, 3, TimeUnit.SECONDS)
    }
}

class RoleSidTypeFixListener extends SaveableListener {
    @Override
    void onChange(Saveable o, XmlFile file) {
        if (o instanceof Jenkins) {
            RoleSidTypeFix.schedule()
        }
    }
}

def listeners = SaveableListener.all()
if (!listeners.any { it.getClass().name == 'RoleSidTypeFixListener' }) {
    listeners.add(new RoleSidTypeFixListener())
}
println "[role-sid-type-fix] boot fix: " + RoleSidTypeFix.fix()
