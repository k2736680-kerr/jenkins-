// 角色分配页「User ID」输入框按钉钉名字搜索。
// 原理：给 auth-commons 的 PrincipalSearchProvider 扩展点注册一个提供者，
// Role Strategy 检测到后会把输入框变成搜索框。只搜已登录过 Jenkins 的人。
// 后台存的仍是钉钉编号，只是页面上按名字找。
// 部署：155 的 /home/hadoop/Projects/jenkins-deploy/init.groovy.d/（Jenkins 重启自动加载），
// 改完可在脚本控制台跑一次立即生效，不用重启。
import hudson.ExtensionList
import hudson.model.User
import hudson.security.SecurityRealm
import io.jenkins.plugins.authcommons.Principal
import io.jenkins.plugins.authcommons.PrincipalSearchProvider
import io.jenkins.plugins.authcommons.PrincipalType

class DingtalkNameSearch extends PrincipalSearchProvider {
    // 系统 / 机器账号不出现在候选里
    private static final Set<String> HIDDEN = [
        'SYSTEM', 'anonymous', 'unknown', 'noreply', 'jenkins', 'root',
    ] as Set

    @Override
    boolean isApplicable(SecurityRealm realm) {
        return true
    }

    @Override
    List<Principal> search(String query, Set<PrincipalType> types, int limit) {
        if (types != null && !types.isEmpty() && !types.contains(PrincipalType.USER)) {
            return []
        }
        def q = (query ?: '').trim().toLowerCase()
        def out = []
        for (User u : User.getAll()) {
            def id = u?.id
            if (!id || HIDDEN.contains(id)) {
                continue
            }
            def name = u.fullName ?: id
            if (name.toLowerCase().contains(q) || id.toLowerCase().contains(q)) {
                out << Principal.user(id, name, id)
            }
        }
        out.sort { a, b -> a.displayName() <=> b.displayName() }
        return out.take(limit > 0 ? limit : 20)
    }

    @Override
    Principal lookup(String sid, PrincipalType type) {
        if (type != PrincipalType.USER || !sid) {
            return null
        }
        def u = User.getById(sid, false)
        return u == null ? null : Principal.user(u.id, u.fullName ?: u.id, u.id)
    }
}

def list = ExtensionList.lookup(PrincipalSearchProvider)
list.findAll { it.getClass().name == 'DingtalkNameSearch' }.each { list.remove(it) }
list.add(new DingtalkNameSearch())
println 'principal_search_installed=true'
