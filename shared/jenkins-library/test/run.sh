#!/bin/sh
# 在 155 jenkins 容器里跑单元测试（Mac 没有 Java）：
#   tar cf - vars test | ssh ... 'rm -rf /tmp/libtest && mkdir /tmp/libtest && tar xf - -C /tmp/libtest && docker cp ...'
# 容器内：
J=$(ls /var/jenkins_home/plugins/snakeyaml-api/WEB-INF/lib/*.jar | head -1):${GROOVY_JAR:-/var/jenkins_home/war/WEB-INF/lib/groovy-all-2.4.21.jar}:$(ls /var/jenkins_home/plugins/workflow-cps/WEB-INF/lib/groovy-cps*.jar | head -1):$(ls /var/jenkins_home/plugins/workflow-step-api/WEB-INF/lib/*.jar | tr "\n" ":")/var/jenkins_home/plugins/workflow-step-api/WEB-INF/classes:$(ls /var/jenkins_home/war/WEB-INF/lib/jenkins-core-*.jar | head -1)
cd "$(dirname "$0")/.." || exit 1
for t in test/syntax-check.groovy test/*Test.groovy; do
  echo "== $t"; java -cp "$J" groovy.ui.GroovyMain "$t" || exit 1
done
