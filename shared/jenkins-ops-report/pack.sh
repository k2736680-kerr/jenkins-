#!/usr/bin/env bash
# Build martech-ops-report.jpi with ClassFilter whitelist on BOTH outer and inner jars.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-/tmp/martech-ops-report.jpi}"
BUILD=$(mktemp -d)
trap 'rm -rf "$BUILD"' EXIT

JAVAC="${JAVAC:-javac}"
JAR="${JAR:-jar}"

mkdir -p "$BUILD/classes/martech/ops/OpsActionParameterDefinition" \
         "$BUILD/classes/martech/ops/OpsReportAction" \
         "$BUILD/classes/martech/ops/LiveLogsAction" \
         "$BUILD/classes/martech/ops/StageLogRedirector" \
         "$BUILD/classes/martech/ops/ProjectAccessAction" \
         "$BUILD/classes/martech/ops/ConfigFileAction" \
         "$BUILD/classes/martech/ops/OpsPanelAction" \
         "$BUILD/classes/martech/ops/PublishAction" \
         "$BUILD/src/martech/ops"

cp "$ROOT"/*.java "$BUILD/src/martech/ops/"
# OpsPermissions uses ResourceBundleHolder.get(OpsPermissions.class), which looks up
# martech/ops/OpsPermissions.properties. The same file is also shipped as Messages.properties
# for other localizer users. Missing the class-named copy breaks the role-strategy UI:
# Localizable.toString() throws and the Manage/Assign Roles pages render empty.
cp "$ROOT/Messages.properties" "$BUILD/classes/martech/ops/"
cp "$ROOT/Messages.properties" "$BUILD/classes/martech/ops/OpsPermissions.properties"
cp "$ROOT/action-index.jelly" "$BUILD/classes/martech/ops/OpsActionParameterDefinition/index.jelly"
cp "$ROOT/action-config.jelly" "$BUILD/classes/martech/ops/OpsActionParameterDefinition/config.jelly"
cp "$ROOT/index.jelly" "$BUILD/classes/martech/ops/OpsReportAction/index.jelly"
cp "$ROOT/LiveLogsAction/index.jelly" "$BUILD/classes/martech/ops/LiveLogsAction/index.jelly"
cp "$ROOT/StageLogRedirector/header.jelly" "$BUILD/classes/martech/ops/StageLogRedirector/header.jelly"
cp "$ROOT/ProjectAccessAction/index.jelly" "$BUILD/classes/martech/ops/ProjectAccessAction/index.jelly"
cp "$ROOT/ConfigFileAction/index.jelly" "$BUILD/classes/martech/ops/ConfigFileAction/index.jelly"
cp "$ROOT/ConfigFileAction/result.jelly" "$BUILD/classes/martech/ops/ConfigFileAction/result.jelly"
cp "$ROOT/OpsPanelAction/index.jelly" "$BUILD/classes/martech/ops/OpsPanelAction/index.jelly"
cp "$ROOT/OpsPanelAction/result.jelly" "$BUILD/classes/martech/ops/OpsPanelAction/result.jelly"
cp "$ROOT/PublishAction/index.jelly" "$BUILD/classes/martech/ops/PublishAction/index.jelly"
cp "$ROOT/ops.sh" "$BUILD/classes/martech/ops/ops.sh"

# Caller must export CP=colon-separated compile classpath
: "${CP:?set CP to jenkins-core + stapler + json-lib + symbol-annotation + spring-security-core + servlet-api + localizer}"

"$JAVAC" -proc:none --release 21 -encoding UTF-8 -cp "$CP" -d "$BUILD/classes" "$BUILD"/src/martech/ops/*.java

cat > "$BUILD/MANIFEST.MF" <<EOF
Manifest-Version: 1.0
Short-Name: martech-ops-report
Long-Name: Martech Ops Report
Plugin-Version: 1.37
Jenkins-Version: 2.479.1
Jenkins-ClassFilter-Whitelisted: true
Plugin-Class: martech.ops.PluginImpl
Group-Id: martech.ops
Plugin-Dependencies: matrix-auth:3.3,credentials:1380.va_435002fa_924,ssh-credentials:1.0,plain-credentials:183.va_de8f1dd5a_2b;resolution:=optional

EOF

( cd "$BUILD/classes" && "$JAR" cfm "$BUILD/martech-ops-report.jar" "$BUILD/MANIFEST.MF" . )
mkdir -p "$BUILD/jpi/META-INF" "$BUILD/jpi/WEB-INF/lib"
cp "$BUILD/MANIFEST.MF" "$BUILD/jpi/META-INF/MANIFEST.MF"
cp "$BUILD/martech-ops-report.jar" "$BUILD/jpi/WEB-INF/lib/"
( cd "$BUILD/jpi" && "$JAR" cfm "$OUT" META-INF/MANIFEST.MF . )
echo "wrote $OUT"
