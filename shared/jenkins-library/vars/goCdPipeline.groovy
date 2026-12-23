// Go CI/CD（单任务）。骨架在 cdCore：构建验证 → 部署测试 → 发布审批 → 部署生产 →（可选）备用服。
//
// 日常入口：任务侧栏「发布」→ 选测试环境 / 生产环境 → 选分支 → 点发布。
//   测试环境：任意非主分支；点发布后 CI → 镜像 → 部署测试（不自动、不 webhook）。
//   生产环境：分支锁 prodBranch；先部署测试 → 管理员「发布审批」→ 部署生产。
//
// 只改 API 文档（docs/api/ 或 swagger bot 提交）自动跳过发布（skipDeployOnDocsOnly 默认开）。
// 打包与部署：goImageBuild 在 worker 打镜像；imageDeploy 到目标机只 pull + compose up。

def call(Map cfg = [:]) {
    def skipDeployOnDocsOnly = cfg.skipDeployOnDocsOnly != false
    def checkMigrations = cfg.checkMigrations == true || cfg.checkMigrations?.toString() == 'true'
    cdCore('go', cfg, [
        settings: { Map c -> [resolved: goSettings(c), img: goImageSettings(c)] },
        afterCheckout: { Map x ->
            // 检出后才知道 Dockerfile，CI 镜像在这里补齐（与正式构建同一版本）。
            // 写了 build.dockerfile 就读那份；没写才读仓库根 Dockerfile。
            if (!x.resolved.image) {
                def dockerFilePath = ''
                if (x.cfg.build instanceof Map) {
                    dockerFilePath = (x.cfg.build.dockerfile ?: '').toString().trim()
                }
                if (!dockerFilePath) {
                    dockerFilePath = 'Dockerfile'
                }
                def ciImage = cdDockerfileArg(dockerFilePath, 'GO_IMAGE')
                if (!ciImage) {
                    error("无法确定 Go 版本：${dockerFilePath} 里没有 ARG GO_IMAGE=golang:<version>")
                }
                x.resolved.image = ciImage
                echo "CI image from ${dockerFilePath} ARG GO_IMAGE: ${ciImage}"
                env.CD_GO_IMAGE = ciImage
            }
            if (skipDeployOnDocsOnly) {
                def changed = sh(script: 'git show --pretty=format: --name-only HEAD', returnStdout: true).trim()
                def files = changed ? changed.readLines().findAll { it?.trim() } : []
                def docsOnly = !files.isEmpty() && files.every { it.startsWith('docs/api/') }
                def swaggerBot = (env.GIT_AUTHOR ?: '').contains('github-actions') && (env.GIT_SUBJECT ?: '').contains('update swagger')
                if (docsOnly || swaggerBot) {
                    env.SKIP_DEPLOY = 'true'
                    env.RUN_TEST = 'false'
                    currentBuild.displayName = "#${env.BUILD_NUMBER} 文档同步 ${env.GIT_SHA}"
                    currentBuild.description = "仅 API 文档同步，跳过发布｜${(env.GIT_SUBJECT ?: '').take(40)}"
                    echo 'docs-only/swagger sync detected, skip deploy'
                }
            }
        },
        verify: { Map x, Object plan ->
            wedataCiReviewGate(
                repositoryUrl: x.cfg.repo ?: env.REPO_URL,
                baseCommit: sh(script: 'git rev-parse HEAD^', returnStdout: true).trim(),
                commit: env.GIT_FULL,
                environment: env.CD_TRACK,
                wedataCiUrl: x.cfg.wedataCiUrl,
                wedataCiCredentialId: x.cfg.wedataCiCredentialId,
                wedataCiGitKeyId: x.cfg.wedataCiGitKeyId
            )
            if (plan?.allExist) {
                echo 'image reuse: review finished, skip Go test'
            } else {
                goVerify(
                    checkout: false,
                    checkMigrations: checkMigrations,
                    test: env.RUN_TEST != 'false',
                    image: x.resolved.image,
                    testCmd: x.resolved.testCmd,
                    env: x.resolved.env,
                    registryCredential: x.img.registryCredential
                )
            }
        },
        build: { Map x, Object plan ->
            // 验证通过后，在同一个工作区打镜像（验过的 = 部署的）。
            goImageBuild(x.img, plan)
            if (env.SKIP_DEPLOY != 'true') {
                goApiDocs(x.cfg)
            }
        },
        stash: { Map x -> stashComposeForDeploy(x.img) },
        unstash: { Map x -> unstashComposeForDeploy() },
        approvalNotice: { Map x -> bytebaseMigration.approvalNotice() ?: '' },
        descExtra: { Map x -> bytebaseMigration.descLink() ?: '' },
    ])
}

/** 业务仓 compose 跟代码走；部署 agent 往往不是构建节点，必须先 stash 再 unstash。 */
def stashComposeForDeploy(Map img) {
    def cf = (img?.envs?.test?.deploy?.composeFile ?: img?.envs?.prod?.deploy?.composeFile ?: '').toString()
    if (!cf) {
        env.CD_COMPOSE_STASHED = 'false'
        return
    }
    if (!fileExists(cf)) {
        error("业务仓缺少 compose：${cf}（deploy.composeFile）")
    }
    bytebaseMigration.pack(img.project)
    stash name: 'go-image-compose', includes: cf
    env.CD_COMPOSE_STASHED = 'true'
    echo "stashed compose for deploy agents: ${cf}"
}

def unstashComposeForDeploy() {
    if (env.CD_COMPOSE_STASHED == 'true') {
        unstash 'go-image-compose'
        echo 'unstashed compose onto deploy agent'
    }
}

@NonCPS
def reviewJsonMap(String text) { new groovy.json.JsonSlurperClassic().parseText(text ?: "{}") }

@NonCPS
def reviewJsonField(String text, String field) {
    def parsed = new groovy.json.JsonSlurperClassic().parseText(text ?: '{}')
    def value = parsed[field]
    return value == null ? '' : value.toString()
}

def wedataCiReviewGate(Map args = [:]) {
    def url = (args.wedataCiUrl ?: env.WEDATA_CI_URL ?: '').toString().trim()
    def credentialId = (args.wedataCiCredentialId ?: env.WEDATA_CI_CREDENTIAL_ID ?: '').toString().trim()
    def keyId = (args.wedataCiGitKeyId ?: env.WEDATA_CI_GIT_KEY_ID ?: '').toString().trim()
    if (!url && args.repositoryUrl?.toString()?.contains('/Ad-Quanta/martechmng-be')) { url = 'http://10.0.30.155:56727' }
    if (!credentialId && args.repositoryUrl?.toString()?.contains('/Ad-Quanta/martechmng-be')) { credentialId = 'wedata-ci-review-token' }
    if (!keyId && args.repositoryUrl?.toString()?.contains('/Ad-Quanta/martechmng-be')) { keyId = 'martechmng-be' }
    if (!url || !credentialId || !keyId) {
        echo 'wedata-ci review gate is not configured for this project'
        return
    }
    withCredentials([string(credentialsId: credentialId, variable: 'WEDATA_CI_TOKEN')]) {
        withEnv(["WEDATA_CI_URL=${url}"]) {
            def payload = groovy.json.JsonOutput.toJson([repository_url: args.repositoryUrl, git_key_id: keyId, commit: args.commit, base_commit: args.baseCommit, environment: args.environment, build_id: env.BUILD_TAG, build_url: env.BUILD_URL])
            writeFile file: 'wedata-ci-review.json', text: payload
            sh 'curl --fail --silent --show-error -X POST -H "Authorization: Bearer $WEDATA_CI_TOKEN" -H "Content-Type: application/json" --data-binary @wedata-ci-review.json "$WEDATA_CI_URL/api/v1/jenkins/reviews" > wedata-ci-review-response.json'
            def reviewId = reviewJsonField(readFile('wedata-ci-review-response.json'), 'review_id')
            if (!(reviewId ==~ /[A-Za-z0-9_]+/)) {
                error("wedata-ci review id is invalid")
            }
            echo "wedata-ci review started ${reviewId}"
            timeout(time: 30, unit: 'MINUTES') {
                waitUntil {
                    sh 'curl --fail --silent --show-error -H "Authorization: Bearer $WEDATA_CI_TOKEN" "$WEDATA_CI_URL/api/v1/jenkins/reviews/' + reviewId + '" > wedata-ci-review-status.json'
                    def statusText = readFile('wedata-ci-review-status.json')
                    def report = reviewJsonMap(statusText)
                    def state = report.status?.toString() ?: ''
                    def verdict = report.verdict?.toString() ?: ''
                    def summary = (report.summary?.toString() ?: '').replace('\n', ' ')
                    def counts = report.finding_counts instanceof Map ? report.finding_counts : [:]
                    def p0 = (counts.P0 ?: 0) as int; def p1 = (counts.P1 ?: 0) as int; def p2 = (counts.P2 ?: 0) as int
                    def reviewSummary = "wedata-ci review=${reviewId} verdict=${verdict ?: state} P0=${p0} P1=${p1} P2=${p2} ${summary}"
                    echo reviewSummary
                    currentBuild.description = ((currentBuild.description ?: '') + " | " + reviewSummary).take(1000)
                    (report.comments ?: []).each { c -> echo "[${c.priority}] ${c.path ?: ''}:${c.start_line ?: ''} ${c.title ?: ''} ${c.body ?: ''}" }
                    if (state == 'completed' && verdict == 'clean') { echo "wedata-ci review clean ${reviewId}"; return true }
                    if (state == 'completed' && verdict == 'findings' && p0 == 0 && p1 == 0) { echo "wedata-ci review passed with P2 findings ${reviewId}"; return true }
                    if (state == 'completed' && (p0 > 0 || p1 > 0)) { input message: "wedata-ci 发现 P0=${p0} P1=${p1} P2=${p2}，请人工审核评论后决定是否继续发布", ok: 'Approve release'; return true }
                    if (['failed', 'cancelled', 'expired'].contains(state) || (state == 'completed' && verdict != 'clean')) { error("wedata-ci review blocked release: ${summary ?: state}") }
                    sleep 10
                    return false
                }
            }
        }
    }
}
