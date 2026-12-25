// Flutter iOS 标准化 CI/CD 流水线（mac-arm64 真机打包 + TestFlight 上传）。
//
// 流程：
//   ENV=test → 检出 → 临时 Keychain 签名 + pod install + 取 TestFlight build+1 + 打 IPA → 归档（可选传 TestFlight）
//   ENV=prod → 检出（锁 prodBranch）→ 打 IPA → 人工审批（可写 Changelog）→ 上传 TestFlight
//
// 安全隔离：每次构建创建独立临时 Keychain 与临时目录，finally/trap 强制销毁并恢复原 Keychain。
// 对接侧栏「发布」页：调用 opsAction.record([project: ..., envs: [:]], ...)，自动列出远端分支并隐藏「运维/配置文件」。

def call(Map cfg = [:]) {
    def projectName = firstText(cfg.projectName, 'flutter-app')
    def repo = firstText(cfg.repo, env.REPO_URL)
    def credentialsId = firstText(cfg.credentialsId, env.CRED_ID, 'github-token')
    def appIdentifier = firstText(cfg.appIdentifier)
    def ascKeyId = firstText(cfg.ascKeyId)
    def ascIssuerId = firstText(cfg.ascIssuerId)
    def ascApiKeyP8Cred = firstText(cfg.ascApiKeyP8Cred)
    def distCertP12Cred = firstText(cfg.distCertP12Cred)
    def distCertPassCred = firstText(cfg.distCertPassCred)
    def provisioningProfileCred = firstText(cfg.provisioningProfileCred)

    if (!repo) {
        error('flutterIosPipeline: 必须配置 repo')
    }
    if (!appIdentifier || !ascKeyId || !ascIssuerId || !ascApiKeyP8Cred ||
        !distCertP12Cred || !distCertPassCred || !provisioningProfileCred) {
        error('flutterIosPipeline: 必须配置 appIdentifier、ascKeyId、ascIssuerId、ascApiKeyP8Cred、distCertP12Cred、distCertPassCred、provisioningProfileCred')
    }

    def testBranch = firstText(cfg.testBranch, 'test')
    def prodBranch = firstText(cfg.prodBranch, 'master')
    def enableProd = !(cfg.enableProd == false || cfg.enableProd?.toString() == 'false')
    def agentLabel = firstText(cfg.label, 'mac-arm64')
    def notifyLabel = firstText(cfg.notifyLabel, 'build')
    def flutterBin = firstText(cfg.flutterBin, 'flutter')
    def xcodePath = firstText(cfg.xcodePath, '/Applications/Xcode.app')
    def exportOptionsPlist = firstText(cfg.exportOptionsPlist, 'ios/ExportOptions.plist')
    def dingtalkCredential = firstText(cfg.dingtalkCredential, 'dingtalk-webhook')
    def notify = !(cfg.notify == false || cfg.notify?.toString() == 'false')
    def uploadTestTrack = (cfg.uploadTestTrack == true || cfg.uploadTestTrack?.toString() == 'true')
    def skipAnalyze = (cfg.skipAnalyze == true || cfg.skipAnalyze?.toString() == 'true')
    def strictAnalyze = (cfg.strictAnalyze == true || cfg.strictAnalyze?.toString() == 'true')
    def skipTests = (cfg.skipTests == true || cfg.skipTests?.toString() == 'true')
    def cocoapodsRetries = (cfg.cocoapodsRetries ?: 3) as int
    def xcodeprojVersion = firstText(cfg.xcodeprojVersion, '1.28.1')
    def defaultChangelog = (cfg.defaultChangelog ?: '').toString()
    def timeoutMin = (cfg.timeoutMinutes ?: 90) as int
    def approvalHours = (cfg.approvalHours ?: cfg.prodApprovalHours ?: 24) as int
    def autoMergePr = (cfg.autoMergePr == true || cfg.autoMergePr?.toString() == 'true')
    def prMergeMethod = firstText(cfg.prMergeMethod, 'merge')
    def prMergeRequireApproval = (cfg.prMergeRequireApproval == true || cfg.prMergeRequireApproval?.toString() == 'true')
    def prMergeTracks = (cfg.prMergeTracks instanceof List && !cfg.prMergeTracks.isEmpty())
        ? cfg.prMergeTracks.collect { it.toString().trim().toLowerCase() }
        : ['test', 'prod']

    def prodDefinesList = (cfg.dartDefines instanceof List) ? cfg.dartDefines.collect { it.toString() } : []
    def testDefinesList = (cfg.testDartDefines instanceof List) ? cfg.testDartDefines.collect { it.toString() } : prodDefinesList

    def stashName = "flutter-ios-${env.BUILD_NUMBER}"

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
                        env.CD_PROD_TARGET = 'TestFlight'

                        env.CD_DRY_RUN = (params['DRY_RUN'] == true || params['DRY_RUN']?.toString() == 'true') ? 'true' : 'false'
                        if (env.CD_DRY_RUN == 'true') {
                            echo 'DRY_RUN：只检出并检查配置和凭据，不合并 PR、不构建、不上传、不审批'
                            goCheckout(repo: repo, credentialsId: credentialsId, branch: useBranch)
                            if (enableProd && resolvedTrack.track == 'prod') {
                                prodApprovalGate.validateReleaseNote(
                                    project: "${projectName}-ios",
                                    target : 'TestFlight',
                                    branch : useBranch,
                                    version: env.GIT_SHA,
                                )
                            }
                            cdStatus.update('构建中')
                            if (!fileExists('pubspec.yaml')) {
                                error('DRY_RUN 发现问题：业务仓根目录缺少 pubspec.yaml')
                            }
                            withCredentials([
                                usernamePassword(credentialsId: credentialsId, usernameVariable: 'GIT_ASKPASS_USER', passwordVariable: 'GIT_ASKPASS_PASS'),
                                file(credentialsId: ascApiKeyP8Cred, variable: 'ASC_P8_FILE'),
                                file(credentialsId: distCertP12Cred, variable: 'IOS_P12_FILE'),
                                string(credentialsId: distCertPassCred, variable: 'IOS_P12_PASSWORD'),
                                file(credentialsId: provisioningProfileCred, variable: 'IOS_PROFILE_FILE'),
                            ]) {
                                echo '凭据均可取到（App Store Connect Key、分发证书及口令、描述文件）'
                            }
                            echo "有效配置摘要 project=${projectName} appIdentifier=${appIdentifier} track=${resolvedTrack.track} branch=${useBranch} enableProd=${enableProd} autoMergePr=${autoMergePr}"
                            echo 'DRY_RUN OK'
                            return
                        }

                        def forceBuild = (params['FORCE_BUILD'] == true || params['FORCE_BUILD']?.toString() == 'true')
                        def shouldUploadTestFlightNow = (resolvedTrack.track == 'test' && uploadTestTrack)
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
                                project: "${projectName}-ios",
                                target : 'TestFlight',
                                branch : env.CD_BRANCH ?: useBranch,
                                version: env.GIT_SHA,
                            )
                        }
                        cdStatus.update('构建中')

                        try {
                            sh 'rm -rf .ci-ios-tmp && mkdir -p .ci-ios-tmp/fastlane && chmod 700 .ci-ios-tmp'
                            writeFile file: '.ci-ios-tmp/Gemfile', text: libraryResource('flutter/Gemfile')
                            writeFile file: '.ci-ios-tmp/fastlane/Fastfile', text: libraryResource('flutter/Fastfile')
                            writeFile file: '.ci-ios-tmp/AppleWWDRCAG3.pem', text: libraryResource('flutter/AppleWWDRCAG3.pem')
                            writeFile file: '.ci-ios-tmp/AppleWWDRCAG6.pem', text: libraryResource('flutter/AppleWWDRCAG6.pem')

                            withCredentials([
                                usernamePassword(credentialsId: credentialsId, usernameVariable: 'GIT_ASKPASS_USER', passwordVariable: 'GIT_ASKPASS_PASS'),
                                file(credentialsId: ascApiKeyP8Cred, variable: 'ASC_P8_FILE'),
                                file(credentialsId: distCertP12Cred, variable: 'IOS_P12_FILE'),
                                string(credentialsId: distCertPassCred, variable: 'IOS_P12_PASSWORD'),
                                file(credentialsId: provisioningProfileCred, variable: 'IOS_PROFILE_FILE'),
                            ]) {
                                withEnv([
                                    "FLUTTER_BIN=${flutterBin}",
                                    "XCODE_PATH=${xcodePath}",
                                    "EXPORT_OPTIONS_PLIST=${exportOptionsPlist}",
                                    "APP_IDENTIFIER=${appIdentifier}",
                                    "APP_STORE_CONNECT_KEY_ID=${ascKeyId}",
                                    "APP_STORE_CONNECT_ISSUER_ID=${ascIssuerId}",
                                    "COCOAPODS_RETRIES=${cocoapodsRetries}",
                                    "XCODEPROJ_VERSION=${xcodeprojVersion}",
                                    "SKIP_ANALYZE=${skipAnalyze ? 'true' : 'false'}",
                                    "STRICT_ANALYZE=${strictAnalyze ? 'true' : 'false'}",
                                    "SKIP_TESTS=${skipTests ? 'true' : 'false'}",
                                    "FORCE_BUILD_FLAG=${forceBuild ? 'true' : 'false'}",
                                    "UPLOAD_TESTFLIGHT_NOW=${shouldUploadTestFlightNow ? 'true' : 'false'}",
                                    "IOS_TESTFLIGHT_CHANGELOG=${defaultChangelog}",
                                    "DART_DEFINES_LINES=${activeDefines.join('\n')}",
                                    "BUILD_NUM=${env.BUILD_NUMBER}",
                                ]) {
                                    sh '''#!/bin/bash
                                        set -euo pipefail
                                        export LANG="${LANG:-en_US.UTF-8}"
                                        export LC_ALL="${LC_ALL:-en_US.UTF-8}"

                                        TMP_DIR="${WORKSPACE}/.ci-ios-tmp"
                                        KEYCHAIN_DIR="${HOME}/Library/Keychains"
                                        mkdir -p "$KEYCHAIN_DIR"
                                        KEYCHAIN_PATH="${KEYCHAIN_DIR}/ci-signing-${BUILD_NUM}.keychain-db"
                                        KEYCHAIN_PASS="$(openssl rand -hex 16)"
                                        ORIG_DEFAULT_KC=""
                                        ORIG_KC_LIST=()

                                        while IFS= read -r kc; do
                                          kc="$(printf '%s' "$kc" | sed 's/^[[:space:]]*"//;s/"[[:space:]]*$//')"
                                          if [ -n "$kc" ] && [ -e "$kc" ]; then
                                            ORIG_KC_LIST+=("$kc")
                                          fi
                                        done < <(security list-keychains -d user)
                                        ORIG_DEFAULT_KC="$(security default-keychain -d user 2>/dev/null | sed 's/^[[:space:]]*"//;s/"[[:space:]]*$//' || true)"

                                        cleanup_ios() {
                                          if [ -n "${ORIG_DEFAULT_KC:-}" ] && [ -e "$ORIG_DEFAULT_KC" ]; then
                                            security default-keychain -d user -s "$ORIG_DEFAULT_KC" >/dev/null 2>&1 || true
                                          fi
                                          if [ "${#ORIG_KC_LIST[@]}" -gt 0 ]; then
                                            security list-keychains -d user -s "${ORIG_KC_LIST[@]}" >/dev/null 2>&1 || true
                                          fi
                                          if [ -f "$KEYCHAIN_PATH" ]; then
                                            security delete-keychain "$KEYCHAIN_PATH" >/dev/null 2>&1 || rm -f "$KEYCHAIN_PATH" 2>/dev/null || true
                                          fi
                                          rm -rf "$TMP_DIR"
                                        }
                                        trap cleanup_ios EXIT

                                        if [ -d "$XCODE_PATH" ] && [ -x /usr/bin/xcode-select ]; then
                                          if [ "$(xcode-select -p 2>/dev/null || true)" != "${XCODE_PATH}/Contents/Developer" ]; then
                                            echo "Current xcode-select: $(xcode-select -p 2>/dev/null || true)"
                                          fi
                                        fi
                                        xcodebuild -version
                                        "$FLUTTER_BIN" --version

                                        # 1. 创建隔离临时 Keychain 并导入签名证书与描述文件
                                        cp "$IOS_P12_FILE" "${TMP_DIR}/dist.p12"
                                        cp "$IOS_PROFILE_FILE" "${TMP_DIR}/app.mobileprovision"
                                        cp "$ASC_P8_FILE" "${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8"
                                        chmod 600 "${TMP_DIR}/dist.p12" "${TMP_DIR}/app.mobileprovision" "${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8"

                                        security delete-keychain "$KEYCHAIN_PATH" >/dev/null 2>&1 || rm -f "$KEYCHAIN_PATH" 2>/dev/null || true
                                        security create-keychain -p "$KEYCHAIN_PASS" "$KEYCHAIN_PATH"
                                        security set-keychain-settings "$KEYCHAIN_PATH"
                                        security list-keychains -d user -s "$KEYCHAIN_PATH"
                                        security default-keychain -d user -s "$KEYCHAIN_PATH"
                                        security unlock-keychain -p "$KEYCHAIN_PASS" "$KEYCHAIN_PATH"
                                        security import "${TMP_DIR}/dist.p12" \
                                          -k "$KEYCHAIN_PATH" \
                                          -P "$IOS_P12_PASSWORD" \
                                          -f pkcs12 \
                                          -A
                                        security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$KEYCHAIN_PASS" "$KEYCHAIN_PATH" >/dev/null
                                        for wwdr in AppleWWDRCAG3 AppleWWDRCAG6; do
                                          if [ -f "${TMP_DIR}/${wwdr}.pem" ]; then
                                            openssl x509 -in "${TMP_DIR}/${wwdr}.pem" -outform der -out "${TMP_DIR}/${wwdr}.cer"
                                            echo "Importing ${wwdr}.cer:"
                                            security import "${TMP_DIR}/${wwdr}.cer" -k "$KEYCHAIN_PATH" -A || true
                                          fi
                                        done
                                        echo "--- find-identity -v ---"
                                        security find-identity -v -p codesigning "$KEYCHAIN_PATH" || true
                                        if ! security find-identity -v -p codesigning "$KEYCHAIN_PATH" | grep -q '1) '; then
                                          echo "--- find-identity (all) ---"
                                          security find-identity -p codesigning "$KEYCHAIN_PATH" || true
                                          if ! security find-identity -p codesigning "$KEYCHAIN_PATH" | grep -q '1) '; then
                                            echo "ERROR: 临时 Keychain 中未找到任何 iOS 代码签名身份，请检查 dist.p12 是否包含完整证书+私钥。" >&2
                                            exit 1
                                          fi
                                          echo "--- verify-cert diagnostic ---"
                                          (openssl pkcs12 -in "${TMP_DIR}/dist.p12" -clcerts -nokeys -passin env:IOS_P12_PASSWORD -out "${TMP_DIR}/leaf.pem" 2>/dev/null \
                                            || openssl pkcs12 -legacy -in "${TMP_DIR}/dist.p12" -clcerts -nokeys -passin env:IOS_P12_PASSWORD -out "${TMP_DIR}/leaf.pem" 2>/dev/null \
                                            || true)
                                          if [ -s "${TMP_DIR}/leaf.pem" ]; then
                                            security verify-cert -p codeSign -L -c "${TMP_DIR}/leaf.pem" -c "${TMP_DIR}/AppleWWDRCAG3.pem" 2>&1 || true
                                          fi
                                          echo "WARN: find-identity -v 未返回有效身份（无桌面 Tart VM 常见 trustd 限制），已确认存在匹配签名身份，继续执行后续构建以验证 codesign。"
                                        fi

                                        PROFILE_DIR="${HOME}/Library/MobileDevice/Provisioning Profiles"
                                        XCODE_PROFILE_DIR="${HOME}/Library/Developer/Xcode/UserData/Provisioning Profiles"
                                        mkdir -p "$PROFILE_DIR" "$XCODE_PROFILE_DIR"
                                        PROFILE_PLIST="${TMP_DIR}/profile.plist"
                                        ruby -e '
                                          raw = File.binread(ARGV[0])
                                          s = raw.index("<?xml".b) or abort("ERROR: mobileprovision 中未找到 <?xml")
                                          e = raw.index("</plist>".b, s) or abort("ERROR: mobileprovision 中未找到 </plist>")
                                          File.binwrite(ARGV[1], raw[s...(e + 8)])
                                        ' "${TMP_DIR}/app.mobileprovision" "$PROFILE_PLIST"
                                        PROFILE_UUID="$(/usr/libexec/PlistBuddy -c 'Print UUID' "$PROFILE_PLIST")"
                                        echo "Provisioning Profile UUID: ${PROFILE_UUID}"
                                        rm -f "${PROFILE_DIR}/${PROFILE_UUID}.mobileprovision" "${XCODE_PROFILE_DIR}/${PROFILE_UUID}.mobileprovision"
                                        cp -f "${TMP_DIR}/app.mobileprovision" "${PROFILE_DIR}/${PROFILE_UUID}.mobileprovision"
                                        cp -f "${TMP_DIR}/app.mobileprovision" "${XCODE_PROFILE_DIR}/${PROFILE_UUID}.mobileprovision"
                                        chmod 644 "${PROFILE_DIR}/${PROFILE_UUID}.mobileprovision" "${XCODE_PROFILE_DIR}/${PROFILE_UUID}.mobileprovision"

                                        # 2. 为 CocoaPods 私有源注入临时 git 鉴权（覆盖系统 osxkeychain，仅作用于 github.com，不污染全局 git config）
                                        cat > "${TMP_DIR}/git-cred-helper.sh" <<'CRED_EOF'
#!/bin/sh
[ "$1" = "get" ] || exit 0
printf 'username=%s\\npassword=%s\\n' "${GIT_ASKPASS_USER:-x-access-token}" "${GIT_ASKPASS_PASS:-}"
CRED_EOF
                                        chmod 700 "${TMP_DIR}/git-cred-helper.sh"
                                        cat > "${TMP_DIR}/git-askpass.sh" <<'ASKPASS_EOF'
#!/bin/sh
case "$1" in
  *Username*) printf '%s\\n' "${GIT_ASKPASS_USER:-}" ;;
  *Password*) printf '%s\\n' "${GIT_ASKPASS_PASS:-}" ;;
  *) printf '\\n' ;;
esac
ASKPASS_EOF
                                        chmod 700 "${TMP_DIR}/git-askpass.sh"
                                        export GIT_CRED_HELPER_PATH="${TMP_DIR}/git-cred-helper.sh"
                                        export GIT_CONFIG_COUNT=2
                                        export GIT_CONFIG_KEY_0='credential.helper'
                                        export GIT_CONFIG_VALUE_0=''
                                        export GIT_CONFIG_KEY_1='credential.https://github.com.helper'
                                        export GIT_CONFIG_VALUE_1='!"$GIT_CRED_HELPER_PATH"'
                                        export GIT_ASKPASS="${TMP_DIR}/git-askpass.sh"
                                        export GIT_TERMINAL_PROMPT=0

                                        run_fastlane() {
                                          if [ -f "${WORKSPACE}/Gemfile.lock" ] && command -v bundle >/dev/null 2>&1 && BUNDLE_GEMFILE="${WORKSPACE}/Gemfile" bundle check >/dev/null 2>&1; then
                                            BUNDLE_GEMFILE="${WORKSPACE}/Gemfile" bundle exec fastlane "$@"
                                          else
                                            fastlane "$@"
                                          fi
                                        }

                                        if [ "$FORCE_BUILD_FLAG" = "true" ]; then
                                          "$FLUTTER_BIN" clean
                                        fi

                                        "$FLUTTER_BIN" pub get

                                        if [ "$SKIP_ANALYZE" != "true" ]; then
                                          if [ "$STRICT_ANALYZE" = "true" ]; then
                                            "$FLUTTER_BIN" analyze
                                          else
                                            "$FLUTTER_BIN" analyze --no-fatal-infos --no-fatal-warnings
                                          fi
                                        fi

                                        if [ "$SKIP_TESTS" != "true" ]; then
                                          "$FLUTTER_BIN" test
                                        fi

                                        # 3. CocoaPods 安装（确保全局 Ruby 可见 xcodeproj，供 Firebase Crashlytics 脚本调用）
                                        if [ -n "$XCODEPROJ_VERSION" ] && command -v gem >/dev/null 2>&1; then
                                          if ! gem list -i xcodeproj -v "$XCODEPROJ_VERSION" >/dev/null 2>&1; then
                                            gem install xcodeproj -v "$XCODEPROJ_VERSION" --no-document || true
                                          fi
                                        fi
                                        (
                                          cd "${WORKSPACE}/ios"
                                          attempt=1
                                          while [ "$attempt" -le "$COCOAPODS_RETRIES" ]; do
                                            if pod install --repo-update; then
                                              exit 0
                                            fi
                                            if [ "$attempt" -eq "$COCOAPODS_RETRIES" ]; then
                                              exit 1
                                            fi
                                            sleep "$((attempt * 15))"
                                            attempt=$((attempt + 1))
                                          done
                                        )

                                        # 4. 解析版本号并从 TestFlight 查询下一构建号
                                        VERSION_RAW="$(ruby -ryaml -e 'puts YAML.load_file("pubspec.yaml")["version"].to_s')"
                                        IOS_MARKETING_VERSION="${VERSION_RAW%%+*}"
                                        MIN_BUILD_NUMBER="0"
                                        if [ "$IOS_MARKETING_VERSION" != "$VERSION_RAW" ]; then
                                          MIN_BUILD_NUMBER="${VERSION_RAW#*+}"
                                        fi

                                        (
                                          cd "$TMP_DIR"
                                          APP_STORE_CONNECT_API_KEY_PATH="${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8" \
                                          IOS_MARKETING_VERSION="$IOS_MARKETING_VERSION" \
                                          MIN_BUILD_NUMBER="$MIN_BUILD_NUMBER" \
                                          BUILD_NUMBER_OUT_FILE="${TMP_DIR}/version.env" \
                                          run_fastlane ios next_build_number
                                        )
                                        . "${TMP_DIR}/version.env"

                                        DART_DEFINE_ARGS=()
                                        while IFS= read -r line; do
                                          if [ -n "$line" ]; then
                                            DART_DEFINE_ARGS+=("--dart-define=${line}")
                                          fi
                                        done <<< "${DART_DEFINES_LINES:-}"

                                        security unlock-keychain -p "$KEYCHAIN_PASS" "$KEYCHAIN_PATH"
                                        security list-keychains -d user
                                        security find-identity -v -p codesigning || true

                                        rm -rf "${WORKSPACE}/build/ios/ipa"
                                        if [ "${#DART_DEFINE_ARGS[@]}" -gt 0 ]; then
                                          "$FLUTTER_BIN" build ipa \
                                            --release \
                                            --build-number="$IOS_BUILD_NUMBER" \
                                            --export-options-plist="$EXPORT_OPTIONS_PLIST" \
                                            "${DART_DEFINE_ARGS[@]}"
                                        else
                                          "$FLUTTER_BIN" build ipa \
                                            --release \
                                            --build-number="$IOS_BUILD_NUMBER" \
                                            --export-options-plist="$EXPORT_OPTIONS_PLIST"
                                        fi

                                        IPA_PATH="$(find "${WORKSPACE}/build/ios/ipa" -name '*.ipa' -print -quit)"
                                        if [ -z "$IPA_PATH" ]; then
                                          echo "ERROR: build/ios/ipa 下未生成 .ipa 文件" >&2
                                          exit 1
                                        fi

                                        if [ "$UPLOAD_TESTFLIGHT_NOW" = "true" ]; then
                                          (
                                            cd "$TMP_DIR"
                                            APP_STORE_CONNECT_API_KEY_PATH="${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8" \
                                            IOS_MARKETING_VERSION="$IOS_MARKETING_VERSION" \
                                            IOS_IPA_PATH="$IPA_PATH" \
                                            IOS_TESTFLIGHT_CHANGELOG="${IOS_TESTFLIGHT_CHANGELOG:-}" \
                                            run_fastlane ios beta
                                          )
                                        fi

                                        cat > "${WORKSPACE}/.ci-ios-meta.properties" <<EOF
FLUTTER_VERSION_NAME=${IOS_MARKETING_VERSION}
FLUTTER_VERSION_CODE=${IOS_BUILD_NUMBER}
EOF
                                    '''
                                }
                            }

                            def metaProps = parseKeyValues(readFile('.ci-ios-meta.properties'))
                            env.FLUTTER_VERSION_NAME = metaProps['FLUTTER_VERSION_NAME'] ?: ''
                            env.FLUTTER_VERSION_CODE = metaProps['FLUTTER_VERSION_CODE'] ?: ''
                            env.FLUTTER_TESTFLIGHT_UPLOADED = shouldUploadTestFlightNow ? 'true' : 'false'

                            archiveArtifacts artifacts: 'build/ios/ipa/*.ipa', allowEmptyArchive: false

                            if (enableProd && resolvedTrack.track == 'prod') {
                                stash name: stashName, includes: 'build/ios/ipa/*.ipa'
                            }

                            env.CD_BUILD_OK = 'true'
                            env.CD_VERIFY_OK = 'true'
                            env.CD_DESC_EXTRA = "版本 v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})" + (env.CD_MERGED_PR ? "｜合并 PR ${env.CD_MERGED_PR}" : '')
                            cdStatus.update((enableProd && resolvedTrack.track == 'prod') ? '待审批' : '构建中')
                        } finally {
                            sh 'rm -rf .ci-ios-tmp .ci-ios-meta.properties'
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
                            node("${notifyLabel}") {
                                dingCard([
                                    credentialId: dingtalkCredential,
                                    project     : "${projectName}-ios",
                                    result      : 'wait',
                                    envName     : "${env.CD_BRANCH}→TestFlight·待审批",
                                    headline    : "【iOS】v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE}) IPA 已打包，待审批上传 TestFlight",
                                    whoLabel    : '写代码',
                                    who         : displayOr(env.GIT_AUTHOR, env.STARTER),
                                    rows        : [
                                        ['点构建', env.STARTER],
                                        ['合并PR', env.CD_MERGED_PR ? "${env.CD_MERGED_PR} (${env.CD_MERGED_PR_HEAD} → ${env.CD_BRANCH})" : ''],
                                        ['版本', "v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})"],
                                        ['提交', "${env.GIT_SHA} (${env.CD_BRANCH})"],
                                        ['说明', env.GIT_SUBJECT],
                                    ],
                                    tip         : '确认后到 Jenkins 点「批准发布」并可填写更新说明。',
                                    atKeys      : [],
                                ])
                            }
                        }

                        def approved = prodApprovalGate.require(
                            project     : "${projectName}-ios",
                            target      : 'TestFlight',
                            branch      : env.CD_BRANCH,
                            version     : env.GIT_SHA,
                            ok          : '批准发布',
                            timeoutHours: approvalHours,
                            extraNotice : "应用版本：v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})\n作者：${displayOr(env.GIT_AUTHOR, '未知')}\n提交说明：${env.GIT_SUBJECT}",
                            parameters  : [
                                text(
                                    name: 'CHANGELOG',
                                    defaultValue: defaultChangelog,
                                    description: 'TestFlight 本轮更新说明（留空则使用默认构建信息）'
                                ),
                            ],
                        )
                        def res = approved.inputResult
                        def approver = approved.approver
                        def changelog = (res instanceof Map) ? (res['CHANGELOG'] ?: '').toString() : defaultChangelog
                        env.FLUTTER_IOS_CHANGELOG = changelog
                        env.CD_DESC_EXTRA = "版本 v${env.FLUTTER_VERSION_NAME} (${env.FLUTTER_VERSION_CODE})｜上传 TestFlight" + (env.CD_MERGED_PR ? "｜合并 PR ${env.CD_MERGED_PR}" : '')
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
                        prodApprovalGate.assertApproved(project: "${projectName}-ios")
                        env.CD_ENV_LABEL = '正式'
                        unstash stashName
                        try {
                            sh 'rm -rf .ci-ios-tmp && mkdir -p .ci-ios-tmp/fastlane && chmod 700 .ci-ios-tmp'
                            writeFile file: '.ci-ios-tmp/Gemfile', text: libraryResource('flutter/Gemfile')
                            writeFile file: '.ci-ios-tmp/fastlane/Fastfile', text: libraryResource('flutter/Fastfile')

                            withCredentials([
                                file(credentialsId: ascApiKeyP8Cred, variable: 'ASC_P8_FILE'),
                            ]) {
                                withEnv([
                                    "APP_IDENTIFIER=${appIdentifier}",
                                    "APP_STORE_CONNECT_KEY_ID=${ascKeyId}",
                                    "APP_STORE_CONNECT_ISSUER_ID=${ascIssuerId}",
                                    "IOS_MARKETING_VERSION=${env.FLUTTER_VERSION_NAME ?: ''}",
                                    "IOS_TESTFLIGHT_CHANGELOG=${env.FLUTTER_IOS_CHANGELOG ?: defaultChangelog}",
                                ]) {
                                    sh '''#!/bin/bash
                                        set -euo pipefail
                                        TMP_DIR="${WORKSPACE}/.ci-ios-tmp"
                                        trap 'rm -rf "$TMP_DIR"' EXIT

                                        cp "$ASC_P8_FILE" "${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8"
                                        chmod 600 "${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8"

                                        IPA_PATH="$(find "${WORKSPACE}/build/ios/ipa" -name '*.ipa' -print -quit)"
                                        if [ -z "$IPA_PATH" ]; then
                                          echo "ERROR: unstash 后未找到 .ipa 文件" >&2
                                          exit 1
                                        fi

                                        cd "$TMP_DIR"
                                        export APP_STORE_CONNECT_API_KEY_PATH="${TMP_DIR}/AuthKey_${APP_STORE_CONNECT_KEY_ID}.p8"
                                        export IOS_IPA_PATH="$IPA_PATH"
                                        export IOS_MARKETING_VERSION="${IOS_MARKETING_VERSION:-}"
                                        export IOS_TESTFLIGHT_CHANGELOG="${IOS_TESTFLIGHT_CHANGELOG:-}"

                                        if [ -f "${WORKSPACE}/Gemfile.lock" ] && command -v bundle >/dev/null 2>&1 && BUNDLE_GEMFILE="${WORKSPACE}/Gemfile" bundle check >/dev/null 2>&1; then
                                          BUNDLE_GEMFILE="${WORKSPACE}/Gemfile" bundle exec fastlane ios beta
                                        else
                                          fastlane ios beta
                                        fi
                                    '''
                                }
                            }

                            env.CD_PROD_DEPLOYED = 'true'
                            cdGitTag(
                                repo              : repo,
                                credentialsId     : credentialsId,
                                label             : notifyLabel,
                                project           : "${projectName}-ios",
                                dingtalkCredential: dingtalkCredential,
                            )
                        } finally {
                            sh 'rm -rf .ci-ios-tmp'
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
                    node("${notifyLabel}") {
                        if (env.CD_PROD_DEPLOYED == 'true') {
                            prodApprovalGate.recordResult('SUCCESS', [project: "${projectName}-ios", archive: true])
                            dingCard([
                                credentialId: dingtalkCredential,
                                project     : "${projectName}-ios",
                                result      : 'success',
                                envName     : "${env.CD_BRANCH}→TestFlight",
                                headline    : "【iOS】已上传 TestFlight",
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
                            def msgHead = (env.FLUTTER_TESTFLIGHT_UPLOADED == 'true') ? 'TestFlight 已上传（测试轨）' : 'IPA 已打包归档（未上传 TestFlight）'
                            dingCard([
                                credentialId: dingtalkCredential,
                                project     : "${projectName}-ios",
                                result      : 'success',
                                envName     : "${env.CD_BRANCH}→iOS构建",
                                headline    : "【iOS】${msgHead}",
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
                        node("${notifyLabel}") {
                            prodApprovalGate.recordResult('UNSTABLE', [project: "${projectName}-ios", archive: true])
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
                    node("${notifyLabel}") {
                        prodApprovalGate.recordResult('FAILURE', [project: "${projectName}-ios", archive: true])
                        dingCard([
                            credentialId: dingtalkCredential,
                            project     : "${projectName}-ios",
                            result      : 'fail',
                            envName     : "${env.CD_BRANCH ?: 'ios'}·${env.CD_ENV_LABEL ?: '构建'}",
                            headline    : "【iOS】${env.CD_ENV_LABEL == '正式' ? 'TestFlight 上传失败' : '构建失败'}",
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
                    node("${notifyLabel}") {
                        prodApprovalGate.recordResult('ABORTED', [project: "${projectName}-ios", archive: true])
                        dingCard([
                            credentialId: dingtalkCredential,
                            project     : "${projectName}-ios",
                            result      : 'cancel',
                            envName     : "${env.CD_BRANCH ?: 'ios'}·已取消",
                            headline    : "【iOS】${cdStatus.label('aborted')}（${env.CD_BUILD_OK == 'true' ? '停在发布审批' : '停在构建阶段'}）",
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
