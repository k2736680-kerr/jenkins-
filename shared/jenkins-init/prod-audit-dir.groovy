// 启动时确保生产发布集中审计目录存在，权限只给 jenkins 用户。
// 共享库 prodApprovalGate 往这里追加 <任务全名，非字母数字改成下划线>.jsonl；
// 插件「发布」页的审计表优先读这里（任务目录被清理后记录仍在）。
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import jenkins.model.Jenkins

def dir = new File(Jenkins.get().rootDir, 'audit/prod-release')
try {
    if (!dir.isDirectory()) {
        Files.createDirectories(dir.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString('rwx------')))
    } else {
        Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString('rwx------'))
    }
    // 上一级 audit 目录同样收紧
    Files.setPosixFilePermissions(dir.parentFile.toPath(), PosixFilePermissions.fromString('rwx------'))
    println "prod-audit-dir: ready ${dir}"
} catch (Throwable t) {
    println "prod-audit-dir: FAILED ${dir} ${t.getClass().simpleName}: ${t.message}"
}
