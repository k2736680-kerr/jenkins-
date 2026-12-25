// Flutter Android 标准化 CI/CD 流水线（worker 容器化构建 + Google Play 发布）。
//
// 流程：
//   ENV=test → 检出 → 容器内 analyze / test / 取 Play 最大 versionCode + 1 / 打 AAB → 上传 Internal（可选）→ 归档产物
//   ENV=prod → 检出（锁 prodBranch）→ 容器内构建 AAB（可选先传 Internal）→ 人工审批选灰度比例 → 上传 Play Production
//
// 对接侧栏「发布」页：调用 opsAction.record([project: ..., envs: [:]], ...)，自动列出远端分支并隐藏「运维/配置文件」。

def call(Map cfg = [:]) {
    def projectName = firstText(cfg.projectName, 'flutter-app')
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def packageName = firstText(cfg.packageName)
    def keystoreCred = firstText(cfg.keystoreCred)
    def storePassCred = firstText(cfg.storePassCred)
    def keyPassCred = firstText(cfg.keyPassCred)
    def keyAlias = firstText(cfg.keyAlias)
    def playServiceAccCred = firstText(cfg.playServiceAccCred)

    if (!repo) {
        error('flutterAndroidPipeline: 必须配置 repo')
    }
    if (!packageName || !keystoreCred || !storePassCred || !keyPassCred || !keyAlias || !playServiceAccCred) {
        error('flutterAndroidPipeline: 必须配置 packageName、keystoreCred、storePassCred、keyPassCred、keyAlias、playServiceAccCred')
    }

    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'master')
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
    def agentLabel = firstText(cfg.label, 'build')
    def flutterImage = firstText(cfg.flutterImage, 'moyoung-cn-guangzhou.cr.volces.com/service/flutter-ci:3.41.8-jdk17-r1-amd64')
    def registryCredential = firstText(cfg.registryCredential, 'volcengine-registry')
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def buildApk = (cfg.buildApk == true || cfg.buildApk?.toString() == 'true')
    def skipAnalyze = (cfg.skipAnalyze == true || cfg.skipAnalyze?.toString() == 'true')
    def strictAnalyze = (cfg.strictAnalyze == true || cfg.strictAnalyze?.toString() == 'true')
    def skipTests = (cfg.skipTests == true || cfg.skipTests?.toString() == 'true')
    def uploadTestTrack = !(cfg.uploadTestTrack == false || cfg.uploadTestTrack?.toString() == 'false')
    def uploadProdInternalFirst = !(cfg.uploadProdInternalFirst == false || cfg.uploadProdInternalFirst?.toString() == 'false')
    def allowEmptyPlayTracks = (cfg.allowEmptyPlayTracks == true || cfg.allowEmptyPlayTracks?.toString() == 'true')
    def pubCacheVolume = firstText(cfg.pubCacheVolume, 'flutter-pub-cache')
    def gradleCacheVolume = firstText(cfg.gradleCacheVolume, 'flutter-gradle-cache')
    def gradleJvmArgs = firstText(cfg.gradleJvmArgs, '-Xmx8192m -XX:MaxMetaspaceSize=1536m -XX:ReservedCodeCacheSize=512m -XX:+UseG1GC -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8')
    def kotlinJvmArgs = firstText(cfg.kotlinJvmArgs, '-Xmx1024m -XX:MaxMetaspaceSize=384m -XX:+UseG1GC')
    def gradleWorkersMax = (cfg.gradleWorkersMax ?: 1) as int
    def timeoutMin = (cfg.timeoutMinutes ?: 60) as int
    def approvalHours = (cfg.approvalHours ?: cfg.prodApprovalHours ?: 24) as int
    def autoMergePr = (cfg.autoMergePr == true || cfg.autoMergePr?.toString() == 'true')
    def prMergeMethod = firstText(cfg.prMergeMethod, 'merge')
    def prMergeRequireApproval = (cfg.prMergeRequireApproval == true || cfg.prMergeRequireApproval?.toString() == 'true')
    def prMergeTracks = (cfg.prMergeTracks instanceof List && !cfg.prMergeTracks.isEmpty())
        ? cfg.prMergeTracks.collect { it.toString().trim().toLowerCase() }
        : ['test', 'prod']

    def prodDefinesList = (cfg.dartDefines instanceof List) ? cfg.dartDefines.collect { it.toString() } : []
    def testDefinesList = (cfg.testDartDefines instanceof List) ? cfg.testDartDefines.collect { it.toString() } : prodDefinesList
    def rolloutChoices = (cfg.rolloutChoices instanceof List && !cfg.rolloutChoices.isEmpty())
        ? cfg.rolloutChoices.collect { it.toString() }
        : ['0.05', '0.10', '0.25', '0.50', '1.0']

    def stashName = "flutter-android-${env.BUILD_NUMBER}"

    // 写入 publish 元数据（envs 留空以自动隐藏「运维」「配置文件」侧栏）
    opsAction.record(
        [project: projectName, envs: [:]],
        [
            repo         : repo,
            credentialsId: credentialsId,
            testBranch   : testBranch,
            prodBranch   : prodBranch,
            enableProd   : enableProd,
        ]
    )

    pipeline {
        agent none
        options {
            timestamps()
            disableConcurrentBuilds()
            buildDiscarder(logRotator(numToKeepStr: '20'))
            preserveStashes(buildCount: 5)
            skipDefaultCheckout()
        }
        stages {
            stage('构建验证') {
                agent { label "${agentLabel}" }
                options { timeout(time: timeoutMin, unit: 'MINUTES') }
                steps {
                    script {
                        env.STARTER = opsAction.starterName()
                        def resolvedTrack = cdResolveTrack(
                            testBranch: testBranch,
                            prodBranch: prodBranch,
                            enableProd: enableProd,
                            env       : params['ENV'],
                            branch    : firstText(cfg.branch, params['BRANCH'], env.BRANCH_NAME, testBranch),
                        )
                        if (resolvedTrack.notBuilt) {
                            echo resolvedTrack.fatal
                            currentBuild.result = 'NOT_BUILT'
                            return
                        }
                        if (resolvedTrack.fatal) {
                            error(resolvedTrack.fatal)
                        }

                        def useBranch = resolvedTrack.branch
                        env.CD_TRACK = resolvedTrack.track
                        env.CD_BRANCH = useBranch
                        env.CD_ENV_LABEL = (resolvedTrack.track == 'prod') ? '正式分支' : '测试'
                        env.CD_PROD_TARGET = 'Google Play 生产轨'

                        env.CD_DRY_RUN = (params['DRY_RUN'] == true || params['DRY_RUN']?.toString() == 'true') ? 'true' : 'false'
                        if (env.CD_DRY_RUN == 'true') {
                            echo 'DRY_RUN：只检出并检查配置和凭据，不合并 PR、不构建、不上传、不审批'
                            goCheckout(repo: repo, credentialsId: credentialsId, branch: useBranch)
                            if (enableProd && resolvedTrack.track == 'prod') {
                                prodApprovalGate.validateReleaseNote(
                                    project: "${projectName}-android",
                                    target : 'Google Play 生产轨',
                                    branch : useBranch,
                                    version: env.GIT_SHA,
                                )
                            }
                            cdStatus.update('构建中')
                            if (!fileExists('pubspec.yaml')) {
                                error('DRY_RUN 发现问题：业务仓根目录缺少 pubspec.yaml')
                            }
                            withCredentials([
                                usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
                                file(credentialsId: keystoreCred, variable: 'KEYSTORE_FILE'),
                                string(credentialsId: storePassCred, variable: 'ANDROID_STORE_PASSWORD'),
                                string(credentialsId: keyPassCred, variable: 'ANDROID_KEY_PASSWORD'),
                                file(credentialsId: playServiceAccCred, variable: 'PLAY_JSON_FILE'),
                            ]) {
                                echo '凭据均可取到（签名库、签名口令、Play 服务账号、镜像仓库）'
                            }
                            echo "有效配置摘要 project=${projectName} package=${packageName} track=${resolvedTrack.track} branch=${useBranch} enableProd=${enableProd} autoMergePr=${autoMergePr}"
                            echo 'DRY_RUN OK'
                            return
                        }

                        def forceBuild = (params['FORCE_BUILD'] == true || params['FORCE_BUILD']?.toString() == 'true')
                        def shouldUploadInternal = (resolvedTrack.track == 'test' && uploadTestTrack) ||
                            (resolvedTrack.track == 'prod' && uploadProdInternalFirst)
                        def activeDefines = (resolvedTrack.track == 'prod') ? prodDefinesList : testDefinesList

                        def checkoutHeadSha = ''
                        def shouldCheckPrMerge = autoMergePr && prMergeTracks.contains(resolvedTrack.track) &&
                            (resolvedTrack.track == 'prod' || useBranch == testBranch)
                        if (shouldCheckPrMerge) {
                            def mergeRes = flutterPrMerge(
                                repo           : repo,
                                credentialsId  : credentialsId,
                                track          : resolvedTrack.track,
                                targetBranch   : useBranch,
                                mergeMethod    : prMergeMethod,
                                requireApproval: prMergeRequireApproval,
                                approvalHours  : approvalHours,
                            )
                            if (mergeRes.merged) {
                                checkoutHeadSha = mergeRes.sha ?: ''
                                env.CD_MERGED_PR = "#${mergeRes.prNumber}"
                                env.CD_MERGED_PR_HEAD = mergeRes.headLabel ?: ''
                                env.CD_MERGED_PR_TITLE = mergeRes.prTitle ?: ''
                            }
                        }

                        goCheckout(repo: repo, credentialsId: credentialsId, branch: useBranch, headSha: checkoutHeadSha)
                        if (enableProd && resolvedTrack.track == 'prod') {
                            prodApprovalGate.validateReleaseNote(
                                project: "${projectName}-android",
                                target : 'Google Play 生产轨',
                                branch : env.CD_BRANCH ?: useBranch,
                                version: env.GIT_SHA,
                            )
                        }
                        cdStatus.update('构建中')

                        try {
                            sh 'rm -rf .ci-flutter-tmp && mkdir -p .ci-flutter-tmp/fastlane && chmod 700 .ci-flutter-tmp'
                            writeFile file: '.ci-flutter-tmp/Gemfile', text: libraryResource('flutter/Gemfile')
                            writeFile file: '.ci-flutter-tmp/fastlane/Fastfile', text: libraryResource('flutter/Fastfile')

                            withCredentials([
                                usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
                                file(credentialsId: keystoreCred, variable: 'KEYSTORE_FILE'),
                                string(credentialsId: storePassCred, variable: 'ANDROID_STORE_PASSWORD'),
                                string(credentialsId: keyPassCred, variable: 'ANDROID_KEY_PASSWORD'),
                                file(credentialsId: playServiceAccCred, variable: 'PLAY_JSON_FILE'),
                            ]) {
                                withEnv([
                                    "FLUTTER_IMAGE=${flutterImage}",
                                    "PACKAGE_NAME=${packageName}",
                                    "ANDROID_KEY_ALIAS=${keyAlias}",
                                    "PUB_CACHE_VOL=${pubCacheVolume}",
                                    "GRADLE_CACHE_VOL=${gradleCacheVolume}",
                                    "GRADLE_JVM_ARGS=${gradleJvmArgs}",
                                    "KOTLIN_JVM_ARGS=${kotlinJvmArgs}",
                                    "GRADLE_WORKERS_MAX=${gradleWorkersMax}",
                                    "SKIP_ANALYZE=${skipAnalyze ? 'true' : 'false'}",
                                    "STRICT_ANALYZE=${strictAnalyze ? 'true' : 'false'}",
                                    "SKIP_TESTS=${skipTests ? 'true' : 'false'}",
                                    "BUILD_APK=${buildApk ? 'true' : 'false'}",
                                    "FORCE_BUILD_FLAG=${forceBuild ? 'true' : 'false'}",
                                    "UPLOAD_INTERNAL=${shouldUploadInternal ? 'true' : 'false'}",
                                    "ALLOW_EMPTY_PLAY_TRACKS=${allowEmptyPlayTracks ? 'true' : 'false'}",
                                    "DART_DEFINES_LINES=${activeDefines.join('\n')}",
                                    "BUILD_NUM=${env.BUILD_NUMBER}",
                                ]) {
                                    sh '''#!/bin/bash
                                        set -euo pipefail

                                        ensure_image() {
                                          img="$1"
                                          if [ "$FORCE_BUILD_FLAG" != "true" ] && docker image inspect "$img" >/dev/null 2>&1; then
                                            echo "image ready: $img"
                                            return 0
                                          fi
                                          dcfg="$(mktemp -d)"
                                          rc=1
                                          cleanup_dcfg() { rm -rf "$dcfg"; }
                                          case "$img" in
                                            *.volces.com/*|*.cr.volces.com/*)
                                              host="${img%%/*}"
                                              if printf '%s' "$REGISTRY_PASSWORD" | DOCKER_CONFIG="$dcfg" docker login "$host" --username "$REGISTRY_USER" --password-stdin >/dev/null; then
                                                DOCKER_CONFIG="$dcfg" docker pull "$img" && rc=0 || rc=$?
                                              fi
                                              ;;
                                            *)
                                              DOCKER_CONFIG="$dcfg" docker pull "$img" && rc=0 || rc=$?
                                              ;;
                                          esac
                                          cleanup_dcfg
                                          if [ "$rc" -ne 0 ]; then
                                            echo "ERROR: 拉取镜像失败: $img" >&2
                                            return 1
                                          fi
                                        }

                                        ensure_image "$FLUTTER_IMAGE"

                                        cp "$KEYSTORE_FILE" android/upload-keystore.jks
                                        chmod 600 android/upload-keystore.jks
                                        cp "$PLAY_JSON_FILE" .ci-flutter-tmp/play-service-account.json
                                        chmod 600 .ci-flutter-tmp/play-service-account.json

                                        cat > android/key.properties <<EOF
storePassword=${ANDROID_STORE_PASSWORD}
keyPassword=${ANDROID_KEY_PASSWORD}
keyAlias=${ANDROID_KEY_ALIAS}
storeFile=/src/android/upload-keystore.jks
EOF
                                        chmod 600 android/key.properties

                                        printf '%s\\n' "${DART_DEFINES_LINES:-}" > .ci-flutter-tmp/dart_defines.txt

                                        HOST_UID="$(id -u)"
                                        HOST_GID="$(id -g)"

                                        cat > .ci-flutter-tmp/run.sh <<'CONTAINER_EOF'
#!/bin/bash
set -euo pipefail

cleanup_inside() {
  if [ -f /src/.ci-flutter-tmp/gradle.properties.bak ]; then
    cp /src/.ci-flutter-tmp/gradle.properties.bak /src/android/gradle.properties
  fi
  chown -R "${HOST_UID}:${HOST_GID}" /src/build /src/.dart_tool /src/android /src/.ci-flutter-tmp 2>/dev/null || true
}
trap cleanup_inside EXIT

cd /src
git config --global --add safe.directory /src >/dev/null 2>&1 || true

VERSION_RAW="$(ruby -ryaml -e 'puts YAML.load_file("pubspec.yaml")["version"].to_s')"
APP_VERSION_NAME="${VERSION_RAW%%+*}"
MIN_VERSION_CODE="0"
if [ "$APP_VERSION_NAME" != "$VERSION_RAW" ]; then
  MIN_VERSION_CODE="${VERSION_RAW#*+}"
fi

# 屏蔽项目 gradle.properties 中的 Mac 本机路径，构建结束后由 trap 恢复工作区原貌
if [ -f android/gradle.properties ]; then
  cp android/gradle.properties .ci-flutter-tmp/gradle.properties.bak
  grep -vE '^(org[.]gradle[.]java[.]home|auro[.]android[.]sdk[.]dir|org[.]gradle[.]daemon|org[.]gradle[.]jvmargs|kotlin[.]daemon[.]jvm[.]options|org[.]gradle[.]workers[.]max|org[.]gradle[.]parallel)=' \
    .ci-flutter-tmp/gradle.properties.bak > android/gradle.properties || true
fi

cat >> android/gradle.properties <<EOF

# Jenkins CI Gradle overrides
org.gradle.daemon=false
org.gradle.jvmargs=${GRADLE_JVM_ARGS}
kotlin.daemon.jvm.options=${KOTLIN_JVM_ARGS}
org.gradle.workers.max=${GRADLE_WORKERS_MAX}
org.gradle.parallel=false
EOF

if [ "$FORCE_BUILD_FLAG" = "true" ]; then
  flutter clean
fi

flutter pub get

if [ "$SKIP_ANALYZE" != "true" ]; then
  if [ "$STRICT_ANALYZE" = "true" ]; then
    flutter analyze
  else
    flutter analyze --no-fatal-infos --no-fatal-warnings
  fi
fi

if [ "$SKIP_TESTS" != "true" ]; then
  flutter test
fi

if [ "$UPLOAD_INTERNAL" = "true" ] || [ "$CD_TRACK" = "prod" ]; then
  (
    cd /src/.ci-flutter-tmp
    PLAY_SERVICE_ACCOUNT_JSON=/src/.ci-flutter-tmp/play-service-account.json \
    MIN_VERSION_CODE="$MIN_VERSION_CODE" \
    BUILD_NUMBER_OUT_FILE=/src/.ci-flutter-tmp/version.env \
    fastlane android next_version_code
  )
  . /src/.ci-flutter-tmp/version.env
else
  ANDROID_VERSION_CODE="$((MIN_VERSION_CODE + BUILD_NUM))"
fi

DART_DEFINE_ARGS=()
while IFS= read -r line; do
  if [ -n "$line" ]; then
    DART_DEFINE_ARGS+=("--dart-define=${line}")
  fi
done < /src/.ci-flutter-tmp/dart_defines.txt

flutter build appbundle \
  --release \
  --build-number="$ANDROID_VERSION_CODE" \
  ${DART_DEFINE_ARGS[@]+"${DART_DEFINE_ARGS[@]}"}

if [ "$BUILD_APK" = "true" ]; then
  flutter build apk \
    --release \
    --build-number="$ANDROID_VERSION_CODE" \
    ${DART_DEFINE_ARGS[@]+"${DART_DEFINE_ARGS[@]}"}
fi

if [ "$UPLOAD_INTERNAL" = "true" ]; then
  (
    cd /src/.ci-flutter-tmp
    AAB_PATH=/src/build/app/outputs/bundle/release/app-release.aab \
    MAPPING_PATH=/src/build/app/outputs/mapping/release/mapping.txt \
    PLAY_SERVICE_ACCOUNT_JSON=/src/.ci-flutter-tmp/play-service-account.json \
    fastlane android internal
  )
fi

cat > /src/.ci-flutter-tmp/meta.properties <<EOF
FLUTTER_VERSION_NAME=${APP_VERSION_NAME}
FLUTTER_VERSION_CODE=${ANDROID_VERSION_CODE}
EOF
CONTAINER_EOF
                                        chmod +x .ci-flutter-tmp/run.sh

                                        docker run --rm --network=host \
                                          -v "${WORKSPACE}:/src" \
                                          -v "${PUB_CACHE_VOL}:/cache/pub" \
                                          -v "${GRADLE_CACHE_VOL}:/cache/gradle" \
                                          -w /src \
                                          -e HOST_UID="$HOST_UID" \
                                          -e HOST_GID="$HOST_GID" \
                                          -e PACKAGE_NAME \
                                          -e CD_TRACK \
                                          -e BUILD_NUM \
                                          -e GRADLE_JVM_ARGS \
                                          -e KOTLIN_JVM_ARGS \
                                          -e GRADLE_WORKERS_MAX \
                                          -e SKIP_ANALYZE \
                                          -e STRICT_ANALYZE \
                                          -e SKIP_TESTS \
                                          -e BUILD_APK \
                                          -e FORCE_BUILD_FLAG \
                                          -e UPLOAD_INTERNAL \
                                          -e ALLOW_EMPTY_PLAY_TRACKS \
                                          "$FLUTTER_IMAGE" \
                                          bash /src/.ci-flutter-tmp/run.sh
                                    '''
                                }
                            }

                            def metaProps = parseKeyValues(readFile('.ci-flutter-tmp/meta.properties'))
                            env.FLUTTER_VERSION_NAME = metaProps['FLUTTER_VERSION_NAME'] ?: ''
                            env.FLUTTER_VERSION_CODE = metaProps['FLUTTER_VERSION_CODE'] ?: ''
                            env.FLUTTER_INTERNAL_UPLOADED = shouldUploadInternal ? 'true' : 'false'

                            def archiveList = ['build/app/outputs/bundle/release/*.aab']
                            if (fileExists('build/app/outputs/mapping/release/mapping.txt')) {
                                archiveList << 'build/app/outputs/mapping/release/mapping.txt'
                            }
                            if (buildApk) {
                                archiveList << 'build/app/outputs/flutter-apk/*.apk'
                            }
                            archiveArtifacts artifacts: archiveList.join(','), allowEmptyArchive: false

                            if (enableProd && resolvedTrack.track == 'prod') {
                                def stashIncludes = ['build/app/outputs/bundle/release/*.aab']
                                if (fileExists('build/app/outputs/mapping/release/mapping.txt')) {
                                    stashIncludes << 'build/app/outputs/mapping/release/mapping.txt'
                                }
                                stash name: stashName, includes: stashIncludes.join(',')
                            }

                            env.CD_BUILD_OK = 'true'
                            env.CD_VERIFY_OK = 'true'
                            env.CD_DESC_EXTRA = "版本 v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})" + (env.CD_MERGED_PR ? "｜合并 PR ${env.CD_MERGED_PR}" : '')
                            cdStatus.update((enableProd && resolvedTrack.track == 'prod') ? '待审批' : '构建中')
                        } finally {
                            sh 'rm -rf .ci-flutter-tmp android/key.properties android/upload-keystore.jks'
                        }
                    }
                }
            }

            stage('发布审批') {
                when {
                    expression {
                        return enableProd && env.CD_TRACK == 'prod' && env.CD_BUILD_OK == 'true'
                    }
                }
                agent none
                steps {
                    script {
                        def allowed = opsAction.prodApprovers()
                        if (!allowed) {
                            error('没有可批准发布的账号。请在任务权限里授予「生产环境发布」，或使用全局 admin。')
                        }
                        if (notify) {
                            node("${agentLabel}") {
                                dingCard([
                                    credentialId: dingtalkCredential,
                                    project     : "${projectName}-android",
                                    result      : 'wait',
                                    envName     : "${env.CD_BRANCH}→生产环境·待审批",
                                    headline    : "【Android】v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE}) 构建完成，待审批发布 Google Play",
                                    whoLabel    : '写代码',
                                    who         : displayOr(env.GIT_AUTHOR, env.STARTER),
                                    rows        : [
                                        ['点构建', env.STARTER],
                                        ['合并PR', env.CD_MERGED_PR ? "${env.CD_MERGED_PR} (${env.CD_MERGED_PR_HEAD} → ${env.CD_BRANCH})" : ''],
                                        ['版本', "v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})"],
                                        ['提交', "${env.GIT_SHA} (${env.CD_BRANCH})"],
                                        ['说明', env.GIT_SUBJECT],
                                    ],
                                    tip         : '确认内测验证无误后，到 Jenkins 点「批准发布」并选择灰度比例。',
                                    atKeys      : [],
                                ])
                            }
                        }

                        def approved = prodApprovalGate.require(
                            project     : "${projectName}-android",
                            target      : 'Google Play 生产轨',
                            branch      : env.CD_BRANCH,
                            version     : env.GIT_SHA,
                            ok          : '批准发布',
                            timeoutHours: approvalHours,
                            extraNotice : "应用版本：v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})\n作者：${displayOr(env.GIT_AUTHOR, '未知')}\n提交说明：${env.GIT_SUBJECT}",
                            parameters  : [
                                choice(
                                    name: 'ROLLOUT',
                                    choices: rolloutChoices,
                                    description: 'Google Play 生产轨灰度比例（1.0 为全量发布）'
                                ),
                            ],
                        )
                        def res = approved.inputResult
                        def approver = approved.approver
                        def rollout = (res instanceof Map) ? displayOr(res['ROLLOUT'], rolloutChoices[0]) : rolloutChoices[0]
                        env.FLUTTER_PLAY_ROLLOUT = rollout
                        env.CD_DESC_EXTRA = "版本 v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})｜Play 灰度 ${rollout}" + (env.CD_MERGED_PR ? "｜合并 PR ${env.CD_MERGED_PR}" : '')
                        cdStatus.update('部署中')
                    }
                }
            }

            stage('部署生产') {
                when {
                    beforeAgent true
                    expression {
                        return enableProd && env.CD_TRACK == 'prod' && env.CD_BUILD_OK == 'true'
                    }
                }
                agent { label "${agentLabel}" }
                options { timeout(time: 30, unit: 'MINUTES') }
                steps {
                    script {
                        prodApprovalGate.assertApproved(project: "${projectName}-android")
                        env.CD_ENV_LABEL = '正式'
                        unstash stashName
                        try {
                            sh 'rm -rf .ci-flutter-tmp && mkdir -p .ci-flutter-tmp/fastlane && chmod 700 .ci-flutter-tmp'
                            writeFile file: '.ci-flutter-tmp/Gemfile', text: libraryResource('flutter/Gemfile')
                            writeFile file: '.ci-flutter-tmp/fastlane/Fastfile', text: libraryResource('flutter/Fastfile')

                            withCredentials([
                                usernamePassword(credentialsId: registryCredential, usernameVariable: 'REGISTRY_USER', passwordVariable: 'REGISTRY_PASSWORD'),
                                file(credentialsId: playServiceAccCred, variable: 'PLAY_JSON_FILE'),
                            ]) {
                                withEnv([
                                    "FLUTTER_IMAGE=${flutterImage}",
                                    "PACKAGE_NAME=${packageName}",
                                    "PLAY_PRODUCTION_ROLLOUT=${env.FLUTTER_PLAY_ROLLOUT ?: rolloutChoices[0]}",
                                ]) {
                                    sh '''#!/bin/bash
                                        set -euo pipefail
                                        if ! docker image inspect "$FLUTTER_IMAGE" >/dev/null 2>&1; then
                                          dcfg="$(mktemp -d)"
                                          host="${FLUTTER_IMAGE%%/*}"
                                          printf '%s' "$REGISTRY_PASSWORD" | DOCKER_CONFIG="$dcfg" docker login "$host" --username "$REGISTRY_USER" --password-stdin >/dev/null
                                          DOCKER_CONFIG="$dcfg" docker pull "$FLUTTER_IMAGE"
                                          rm -rf "$dcfg"
                                        fi

                                        cp "$PLAY_JSON_FILE" .ci-flutter-tmp/play-service-account.json
                                        chmod 600 .ci-flutter-tmp/play-service-account.json

                                        HOST_UID="$(id -u)"
                                        HOST_GID="$(id -g)"

                                        docker run --rm --network=host \
                                          -v "${WORKSPACE}:/src" \
                                          -w /src/.ci-flutter-tmp \
                                          -e PACKAGE_NAME \
                                          -e PLAY_PRODUCTION_ROLLOUT \
                                          -e HOST_UID="$HOST_UID" \
                                          -e HOST_GID="$HOST_GID" \
                                          "$FLUTTER_IMAGE" \
                                          bash -c '
                                            set -euo pipefail
                                            trap "chown -R ${HOST_UID}:${HOST_GID} /src/.ci-flutter-tmp 2>/dev/null || true" EXIT
                                            AAB_PATH=/src/build/app/outputs/bundle/release/app-release.aab \
                                            MAPPING_PATH=/src/build/app/outputs/mapping/release/mapping.txt \
                                            PLAY_SERVICE_ACCOUNT_JSON=/src/.ci-flutter-tmp/play-service-account.json \
                                            fastlane android production_rollout
                                          '
                                    '''
                                }
                            }

                            env.CD_PROD_DEPLOYED = 'true'
                            cdGitTag(
                                repo              : repo,
                                credentialsId     : credentialsId,
                                label             : agentLabel,
                                project           : "${projectName}-android",
                                dingtalkCredential: dingtalkCredential,
                                reuseCurrentNode  : true,
                            )
                        } finally {
                            sh 'rm -rf .ci-flutter-tmp'
                        }
                    }
                }
            }
        }
        post {
            success {
                script {
                    if (currentBuild.result == 'NOT_BUILT') {
                        return
                    }
                    if (env.CD_DRY_RUN == 'true') {
                        currentBuild.description = "演练完成｜${env.CD_BRANCH ?: ''}｜${(env.GIT_SHA ?: '').take(7)}"
                        return
                    }
                    cdStatus.finish('success')
                    if (!notify) {
                        return
                    }
                    def ver = env.FLUTTER_VERSION_NAME ? "v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})" : ''
                    def atWho = (env.GIT_AUTHOR && env.GIT_AUTHOR_IS_BOT != 'true') ? env.GIT_AUTHOR : env.STARTER
                    node("${agentLabel}") {
                        if (env.CD_PROD_DEPLOYED == 'true') {
                            prodApprovalGate.recordResult('SUCCESS', [project: "${projectName}-android", archive: true])
                            dingCard([
                                credentialId: dingtalkCredential,
                                project     : "${projectName}-android",
                                result      : 'success',
                                envName     : "${env.CD_BRANCH}→生产环境",
                                headline    : "【Android】已发布 Google Play 生产轨（比例 ${env.FLUTTER_PLAY_ROLLOUT}）",
                                whoLabel    : '发布人',
                                who         : displayOr(env.CD_PROD_APPROVER, '未知'),
                                rows        : [
                                    ['点构建', env.STARTER],
                                    ['写代码', env.GIT_AUTHOR],
                                    ['合并PR', env.CD_MERGED_PR ? "${env.CD_MERGED_PR} (${env.CD_MERGED_PR_HEAD} → ${env.CD_BRANCH})" : ''],
                                    ['版本', ver],
                                    ['提交', env.GIT_SHA],
                                    ['说明', env.GIT_SUBJECT],
                                ],
                                atKeys      : atWho ? [atWho] : [],
                            ])
                        } else {
                            def trackLabel = (env.FLUTTER_INTERNAL_UPLOADED == 'true') ? 'Google Play 内测轨已上传' : '仅打包归档（未上传 Play）'
                            dingCard([
                                credentialId: dingtalkCredential,
                                project     : "${projectName}-android",
                                result      : 'success',
                                envName     : "${env.CD_BRANCH}→Play内测",
                                headline    : "【Android】${trackLabel}",
                                whoLabel    : '写代码',
                                who         : displayOr(env.GIT_AUTHOR, env.STARTER),
                                rows        : [
                                    ['点构建', env.STARTER],
                                    ['合并PR', env.CD_MERGED_PR ? "${env.CD_MERGED_PR} (${env.CD_MERGED_PR_HEAD} → ${env.CD_BRANCH})" : ''],
                                    ['版本', ver],
                                    ['提交', env.GIT_SHA],
                                    ['说明', env.GIT_SUBJECT],
                                ],
                                atKeys      : atWho ? [atWho] : [],
                            ])
                        }
                    }
                }
            }
            unstable {
                script {
                    if (env.CD_DRY_RUN != 'true' && env.CD_PROD_DEPLOYED == 'true' && env.CD_RESULT_RECORDED != 'true') {
                        cdStatus.finish('unstable')
                        node("${agentLabel}") {
                            prodApprovalGate.recordResult('UNSTABLE', [project: "${projectName}-android", archive: true])
                        }
                    }
                }
            }
            failure {
                script {
                    cdStatus.finish('failure')
                    if (!notify) {
                        return
                    }
                    def atWho = (env.GIT_AUTHOR && env.GIT_AUTHOR_IS_BOT != 'true') ? env.GIT_AUTHOR : env.STARTER
                    node("${agentLabel}") {
                        prodApprovalGate.recordResult('FAILURE', [project: "${projectName}-android", archive: true])
                        dingCard([
                            credentialId: dingtalkCredential,
                            project     : "${projectName}-android",
                            result      : 'fail',
                            envName     : "${env.CD_BRANCH ?: 'android'}·${env.CD_ENV_LABEL ?: '构建'}",
                            headline    : "【Android】${env.CD_ENV_LABEL == '正式' ? 'Google Play 生产发布失败' : '构建/上传失败'}",
                            whoLabel    : env.CD_PROD_APPROVER ? '发布人' : '写代码',
                            who         : env.CD_PROD_APPROVER ?: (env.GIT_AUTHOR ?: (env.STARTER ?: '未知')),
                            rows        : [
                                ['点构建', env.STARTER],
                                ['合并PR', env.CD_MERGED_PR ? "${env.CD_MERGED_PR} (${env.CD_MERGED_PR_HEAD} → ${env.CD_BRANCH})" : ''],
                                ['版本', env.FLUTTER_VERSION_NAME ? "v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})" : ''],
                                ['提交', env.GIT_SHA],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            atKeys      : atWho ? [atWho] : [],
                        ])
                    }
                }
            }
            aborted {
                script {
                    cdStatus.finish('aborted')
                    if (!notify) {
                        return
                    }
                    node("${agentLabel}") {
                        prodApprovalGate.recordResult('ABORTED', [project: "${projectName}-android", archive: true])
                        dingCard([
                            credentialId: dingtalkCredential,
                            project     : "${projectName}-android",
                            result      : 'cancel',
                            envName     : "${env.CD_BRANCH ?: 'android'}·已取消",
                            headline    : "【Android】${cdStatus.label('aborted')}（${env.CD_BUILD_OK == 'true' ? '停在发布审批' : '停在构建阶段'}）",
                            whoLabel    : '发起人',
                            who         : displayOr(env.STARTER, '系统'),
                            rows        : [
                                ['版本', env.FLUTTER_VERSION_NAME ? "v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})" : ''],
                                ['提交', env.GIT_SHA],
                                ['说明', env.GIT_SUBJECT],
                            ],
                            atKeys      : [],
                        ])
                    }
                }
            }
        }
    }
}

def displayOr(Object raw, String fallback = '') {
    def t = raw?.toString()?.trim()
    return (t && t != 'null') ? t : fallback
}

def firstText(Object... items) {
    for (def item : items) {
        def text = item?.toString()?.trim()
        if (text && text != 'null') {
            return text
        }
    }
    return ''
}

def parseKeyValues(String content) {
    def result = [:]
    if (!content) {
        return result
    }
    for (def raw : content.readLines()) {
        def line = raw?.trim()
        if (!line || line.startsWith('#')) {
            continue
        }
        def idx = line.indexOf('=')
        if (idx > 0) {
            def k = line.substring(0, idx).trim()
            def v = line.substring(idx + 1).trim()
            result[k] = v
        }
    }
    return result
}
