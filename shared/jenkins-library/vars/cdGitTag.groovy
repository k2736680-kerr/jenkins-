// 生产发布成功后的后置动作：给业务仓本次上线的 commit 打一个 annotated git tag。
//
// 规则：
//   - 只在生产发布成功（CD_TRACK=prod 且 CD_PROD_DEPLOYED=true）之后触发。
//   - 测试发布、DRY_RUN、BACKUP_ONLY、BUILD_ONLY/SKIP_DEPLOY、审批拒绝/超时/取消、部署失败都不打。
//   - 生产已成功、备用服失败（构建黄色）仍会打，因为生产已经上线。
//   - 没有业务仓的任务（repo 为空，如 magpie / seaweedfs / dagster）跳过并打日志。
//   - tag 名：prod-<sha7>（不写时间，annotated tag 自带打 tag 时间）。
//   - tag 正文：发布页填写的「发布说明」全文，不截断、不塞其他字段。
//   - 幂等：远端同名 tag 已指向同一个 commit 时跳过并打日志；指向不同 commit 则报错（标黄不强覆盖）。
//   - 打 tag 人：批准发布的人（CD_PROD_APPROVER_ID），邮箱取 Jenkins 用户资料里的邮箱；
//     无邮箱或为机器人账号则标黄告警，绝不使用 root / jenkins / github-actions[bot]。
//   - 在 build 节点执行，部署机不碰 git。
//   - 失败不把已成功的生产发布改成 FAILURE：构建标黄（UNSTABLE）+ 钉钉告警一次。

def call(Map cfg = [:]) {
    def plan = evaluate(cfg)
    if (!plan.run) {
        echo "GIT TAG SKIP ${plan.reason}"
        return [status: 'SKIP', reason: plan.reason, tagName: plan.tagName ?: '']
    }

    def tagName = plan.tagName
    def repo = plan.repo
    def gitFull = plan.gitFull
    def credentialsId = plan.credentialsId
    def agentLabel = plan.label
    def project = plan.project
    def dingtalkCredential = plan.dingtalkCredential
    def releaseNote = plan.releaseNote

    try {
        def tagger = resolveTagger(plan.approverId)
        if (!tagger.ok) {
            return handleFailure(tagName, tagger.reason, project, dingtalkCredential)
        }

        def useSsh = isSshRepo(repo)
        def pushStatus = ''
        def runOnNode = {
            def msgFile = ".ci-git-tag-msg-${env.BUILD_NUMBER ?: '0'}.txt"
            try {
                writeFile file: msgFile, text: releaseNote
                def envVars = [
                    "TAG_REPO=${repo}",
                    "TAG_NAME=${tagName}",
                    "TAG_FULL=${gitFull}",
                    "TAG_SHA7=${gitFull.take(7)}",
                    "TAG_MSG_FILE=${msgFile}",
                    "GIT_AUTHOR_NAME=${tagger.name}",
                    "GIT_AUTHOR_EMAIL=${tagger.email}",
                    "GIT_COMMITTER_NAME=${tagger.name}",
                    "GIT_COMMITTER_EMAIL=${tagger.email}",
                    'GIT_TERMINAL_PROMPT=0',
                ]
                def scriptBody = '''#!/bin/bash
set -euo pipefail
abs_msg="$(pwd)/${TAG_MSG_FILE}"
tmp_dir="$(mktemp -d)"
trap 'rm -rf "$tmp_dir"' EXIT

remote_lines="$(git ls-remote "$TAG_REPO" "refs/tags/${TAG_NAME}" "refs/tags/${TAG_NAME}^{}" || true)"
if [ -n "$remote_lines" ]; then
  peeled_sha="$(printf '%s\\n' "$remote_lines" | awk '$2 ~ /\\^\\{\\}$/ { print $1; exit }')"
  direct_sha="$(printf '%s\\n' "$remote_lines" | awk '$2 !~ /\\^\\{\\}$/ { print $1; exit }')"
  target_sha="${peeled_sha:-$direct_sha}"
  if [ "$target_sha" = "$TAG_FULL" ]; then
    echo "GIT TAG SKIP ${TAG_NAME} (already points to ${TAG_SHA7})"
    exit 0
  fi
  echo "GIT TAG CONFLICT: remote ${TAG_NAME} points to ${target_sha}, expected ${TAG_FULL}" >&2
  exit 2
fi

git init --bare --quiet "$tmp_dir/r.git"
git -C "$tmp_dir/r.git" fetch --no-tags --depth=1 "$TAG_REPO" "$TAG_FULL"
git -C "$tmp_dir/r.git" tag -a "$TAG_NAME" "$TAG_FULL" -F "$abs_msg"
git -C "$tmp_dir/r.git" push "$TAG_REPO" "refs/tags/${TAG_NAME}"
echo "GIT TAG OK ${TAG_NAME}"
'''
                if (useSsh) {
                    withCredentials([sshUserPrivateKey(credentialsId: credentialsId, keyFileVariable: 'GIT_TAG_KEY')]) {
                        withEnv(envVars) {
                            pushStatus = sh(
                                script: "GIT_SSH_COMMAND='ssh -i \"\$GIT_TAG_KEY\" -o IdentitiesOnly=yes -o StrictHostKeyChecking=no -o BatchMode=yes' bash -s <<'__CD_GIT_TAG_EOF__'\n${scriptBody}\n__CD_GIT_TAG_EOF__",
                                returnStdout: true,
                            ).trim()
                        }
                    }
                } else {
                    withCredentials([gitUsernamePassword(credentialsId: credentialsId, gitToolName: 'Default')]) {
                        withEnv(envVars) {
                            pushStatus = sh(script: scriptBody, returnStdout: true).trim()
                        }
                    }
                }
                if (pushStatus) {
                    echo pushStatus
                }
            } finally {
                sh "rm -f '${msgFile}'"
            }
        }

        // 已在节点上时不额外套 node，避免占用双执行器
        if (env.NODE_NAME && (!agentLabel || env.NODE_NAME == agentLabel || (cfg.reuseCurrentNode == true))) {
            runOnNode()
        } else {
            node("${agentLabel}") {
                runOnNode()
            }
        }

        env.CD_GIT_TAG_DONE = 'true'
        env.CD_GIT_TAG_NAME = tagName
        def finalStatus = pushStatus.contains('GIT TAG SKIP') ? 'SKIP' : 'OK'
        return [status: finalStatus, tagName: tagName, reason: '']
    } catch (Throwable t) {
        def err = (t.message ?: t.getClass().simpleName).toString().replaceAll(/\r?\n/, ' ').trim()
        if (err.length() > 240) {
            err = err.substring(0, 240) + '…'
        }
        return handleFailure(tagName, err, project, dingtalkCredential)
    }
}

/** 判断是否应打 tag（纯函数，方便单元测试）。 */
@NonCPS
def evaluate(Map cfg = [:]) {
    if (env.CD_GIT_TAG_DONE == 'true') {
        return [run: false, reason: 'already_done']
    }
    if (env.CD_DRY_RUN == 'true') {
        return [run: false, reason: 'dry_run']
    }
    if (env.CD_BACKUP_ONLY == 'true') {
        return [run: false, reason: 'backup_only']
    }
    if (env.SKIP_DEPLOY == 'true' || env.BUILD_ONLY == 'true') {
        return [run: false, reason: 'skip_deploy_or_build_only']
    }
    if (env.CD_TRACK != 'prod') {
        return [run: false, reason: "track=${env.CD_TRACK ?: 'unknown'}"]
    }
    if (env.CD_PROD_DEPLOYED != 'true') {
        return [run: false, reason: 'prod_not_deployed']
    }
    def repo = (cfg.repo ?: '').toString().trim()
    if (!repo) {
        return [run: false, reason: 'no_repo']
    }
    def gitFull = (cfg.gitFull ?: env.GIT_FULL ?: '').toString().trim()
    if (!gitFull || !(gitFull ==~ /[0-9a-fA-F]{7,40}/)) {
        return [run: false, reason: 'invalid_git_full']
    }
    def sha7 = gitFull.take(7).toLowerCase()
    def tagName = "prod-${sha7}"
    def rawNote = cfg.containsKey('releaseNote') ? cfg.releaseNote : (env.CD_RELEASE_NOTE ?: (params ? params['RELEASE_NOTE'] : ''))
    def releaseNote = (rawNote == null) ? '' : rawNote.toString().trim()
    if (releaseNote == 'null' || releaseNote.replaceAll(/[\s\u3000]+/, '').isEmpty()) {
        return [run: false, reason: 'empty_release_note', tagName: tagName]
    }
    def approverId = (cfg.approverId ?: env.CD_PROD_APPROVER_ID ?: '').toString().trim()
    def credentialsId = (cfg.credentialsId ?: (isSshRepo(repo) ? 'git-mario' : 'github-token')).toString().trim()
    def label = (cfg.label ?: 'build').toString().trim()
    def project = (cfg.project ?: env.JOB_BASE_NAME ?: env.JOB_NAME ?: 'app').toString().trim()
    def dingtalkCredential = (cfg.dingtalkCredential ?: env.CD_DINGTALK_CREDENTIAL ?: 'dingtalk-webhook').toString().trim()
    return [
        run               : true,
        repo              : repo,
        gitFull           : gitFull,
        tagName           : tagName,
        releaseNote       : releaseNote,
        approverId        : approverId,
        credentialsId     : credentialsId,
        label             : label,
        project           : project,
        dingtalkCredential: dingtalkCredential,
    ]
}

@NonCPS
def isSshRepo(String repo) {
    def r = (repo ?: '').trim().toLowerCase()
    return r.startsWith('git@') || r.startsWith('ssh://')
}

@NonCPS
def isForbiddenIdentity(String name, String email) {
    def n = (name ?: '').trim().toLowerCase()
    def e = (email ?: '').trim().toLowerCase()
    if (n in ['root', 'jenkins', 'github-actions[bot]', 'github', 'unknown'] || n.contains('[bot]')) {
        return true
    }
    if (e.endsWith('@local') || e.endsWith('@localhost') || e.endsWith('.localdomain') || e.startsWith('root@') || e.startsWith('jenkins@')) {
        return true
    }
    return false
}

/** 解析批准发布人的 git tagger 身份（姓名 + Jenkins 资料里的邮箱）。 */
@NonCPS
def resolveTagger(String approverId) {
    def id = (approverId ?: '').toString().trim()
    if (!id) {
        return [ok: false, reason: '缺少审批人 ID（CD_PROD_APPROVER_ID），无法打 tag']
    }
    if (isForbiddenIdentity(id, '')) {
        return [ok: false, reason: "审批人账号 ${id} 不能用于打 tag"]
    }
    def name = (env.CD_PROD_APPROVER ?: id).toString().trim()
    def email = ''
    try {
        def u = hudson.model.User.getById(id, false)
        if (u != null) {
            def dn = (u.getDisplayName() ?: u.fullName ?: '').toString().trim()
            if (dn && !isForbiddenIdentity(dn, '')) {
                name = dn
            }
            def mailProp = u.getProperty(hudson.tasks.Mailer.UserProperty)
            email = (mailProp?.address ?: '').toString().trim()
        }
    } catch (Throwable t) {
        return [ok: false, reason: "读取审批人 ${id} Jenkins 资料失败：${t.getClass().simpleName}"]
    }
    if (!email) {
        return [ok: false, reason: "审批人 ${name}（${id}）的 Jenkins 资料未配置邮箱，拒绝打 tag"]
    }
    if (isForbiddenIdentity(name, email)) {
        return [ok: false, reason: "审批人身份 ${name} <${email}> 不允许用于打 tag"]
    }
    return [ok: true, name: name, email: email]
}

def handleFailure(String tagName, String reason, String project, String dingtalkCredential) {
    env.CD_GIT_TAG_DONE = 'true'
    env.CD_GIT_TAG_FAILED = 'true'
    env.CD_GIT_TAG_ERROR = reason
    echo "GIT TAG FAILED ${tagName} reason=${reason}"
    try {
        unstable("生产已发布，git tag 失败：${reason}")
    } catch (Throwable ignored) {
        currentBuild.result = currentBuild.result ?: 'UNSTABLE'
    }
    if (env.CD_GIT_TAG_ALERTED != 'true') {
        env.CD_GIT_TAG_ALERTED = 'true'
        try {
            cdNotify('gitTagFailed', [
                credentialId: dingtalkCredential,
                project     : project,
                tagName     : tagName,
                reason      : reason,
            ])
        } catch (Throwable t) {
            echo "GIT_TAG_ALERT_FAILED err=${t.getClass().simpleName}"
        }
    }
    return [status: 'FAILED', tagName: tagName, reason: reason]
}
