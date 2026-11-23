/** 账号 id → 给人看的名字。长 id 解析不到名称时不把 id 写出来。 */
def call(String id) {
    def raw = id?.toString()?.trim()
    if (!raw) {
        return ''
    }
    try {
        def u = hudson.model.User.getById(raw, false)
        def dn = (u?.getDisplayName() ?: u?.fullName ?: '').toString().trim()
        if (dn && dn != raw && !(dn ==~ /(?i)^[0-9A-Za-z_-]{20,}$/)) {
            return dn
        }
    } catch (Throwable ignored) {
    }
    if (raw ==~ /(?i)^[0-9A-Za-z_-]{20,}$/) {
        return ''
    }
    return raw
}
