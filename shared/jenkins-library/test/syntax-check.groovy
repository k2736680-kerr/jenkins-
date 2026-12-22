// 语法检查：解析 vars/*.groovy 全部文件（Jenkins 自动导入 NonCPS，这里用 ImportCustomizer 模拟）
import org.codehaus.groovy.control.CompilerConfiguration
import org.codehaus.groovy.control.customizers.ImportCustomizer
def cc = new CompilerConfiguration()
cc.addCompilationCustomizers(new ImportCustomizer().addImports('com.cloudbees.groovy.cps.NonCPS'))
int bad = 0
new File('vars').eachFileMatch(~/.*\.groovy$/) { f ->
    try { new GroovyShell(cc).parse(f) } catch (Throwable e) { println "SYNTAX FAIL ${f.name}: ${e.message.readLines()[0..2].join(' | ')}"; bad++ }
}
if (bad) System.exit(1)
println 'SYNTAX OK'
